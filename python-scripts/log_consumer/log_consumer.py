import json
import os
import re
import time
import hashlib  # Compute SHA-256 in Python to avoid SQL HASHBYTES parameter issues
from threading import Thread, Lock

import pandas as pd
import pika
import pyodbc

# --- Configuration ---
RABBITMQ_HOST = os.environ.get('RABBITMQ_HOST', 'rabbitmq')
QUEUE_NAME = 'log_queue'

# --- SQL Server Connection Details ---
DB_SERVER = os.environ.get('DB_SERVER', 'sqlserver')
DB_NAME = os.environ.get('DB_NAME', 'log_analysis')
DB_USER = os.environ.get('DB_USER', 'sa')
DB_PASSWORD = os.environ.get('DB_PASSWORD', 'YourStrong!Password123')

# --- Batching Configuration ---
log_batch = []
batch_lock = Lock()
MAX_BATCH_SIZE = 500000
MAX_BATCH_TIME = 10

# --- Database Connection ---
db_connection = None

def create_database_if_not_exists():
    """Create database using connection to master database (needed in fresh Docker SQL Server)."""
    try:
        print(f"[*] Ensuring database '{DB_NAME}' exists...")
        master_conn_str = (
            f'DRIVER={{ODBC Driver 17 for SQL Server}};SERVER={DB_SERVER};DATABASE=master;'
            f'UID={DB_USER};PWD={DB_PASSWORD};TrustServerCertificate=yes'
        )
        master_conn = pyodbc.connect(master_conn_str)
        master_conn.autocommit = True
        cur = master_conn.cursor()
        cur.execute("SELECT name FROM sys.databases WHERE name = ?", (DB_NAME,))
        if not cur.fetchone():
            cur.execute(f"CREATE DATABASE [{DB_NAME}]")
            print(f"[*] Database {DB_NAME} created")
        cur.close()
        master_conn.close()
        return True
    except Exception as e:
        print(f"[!] Database creation check failed: {e}")
        try:
            if 'cur' in locals():
                cur.close()
            if 'master_conn' in locals():
                master_conn.close()
        except Exception:
            pass
        return False

def initialize_database():
    """Initializes the connection to the SQL Server, sets up star schema tables, fixes column types, and adds indexes."""
    global db_connection
    try:
        # Ensure DB exists (important in Docker on first run)
        create_database_if_not_exists()

        print("[*] Initializing SQL Server connection...")
        conn_str = (
            f"DRIVER={{ODBC Driver 17 for SQL Server}};SERVER={DB_SERVER};DATABASE={DB_NAME};"
            f"UID={DB_USER};PWD={DB_PASSWORD};TrustServerCertificate=yes"
        )
        db_connection = pyodbc.connect(conn_str)
        cursor = db_connection.cursor()

        # --- Dimension: DateTime ---
        cursor.execute("""
        IF NOT EXISTS (SELECT * FROM sysobjects WHERE name='dim_datetime' and xtype='U')
        CREATE TABLE dim_datetime (
            id INT IDENTITY(1,1) PRIMARY KEY,
            full_datetime DATETIME2(3) UNIQUE,
            year INT,
            month INT,
            day INT,
            hour INT,
            minute INT,
            second INT,
            weekday NVARCHAR(20)
        );
        """)

        # --- Dimension: Server ---
        cursor.execute("""
        IF NOT EXISTS (SELECT * FROM sysobjects WHERE name='dim_server' and xtype='U')
        CREATE TABLE dim_server (
            id INT IDENTITY(1,1) PRIMARY KEY,
            server_id NVARCHAR(255),
            server_type NVARCHAR(100),
            UNIQUE(server_id, server_type)
        );
        """)

        # --- Dimension: Actor ---
        cursor.execute("""
        IF NOT EXISTS (SELECT * FROM sysobjects WHERE name='dim_actor' and xtype='U')
        CREATE TABLE dim_actor (
            id INT IDENTITY(1,1) PRIMARY KEY,
            actor_name NVARCHAR(100) UNIQUE
        );
        """)

        # --- Dimension: Log Type ---
        cursor.execute("""
        IF NOT EXISTS (SELECT * FROM sysobjects WHERE name='dim_log_type' and xtype='U')
        CREATE TABLE dim_log_type (
            id INT IDENTITY(1,1) PRIMARY KEY,
            type_name NVARCHAR(100) UNIQUE
        );
        """)

        # --- Dimension: Topic (for ERROR log analysis only) ---
        cursor.execute("""
        IF NOT EXISTS (SELECT * FROM sysobjects WHERE name='dim_topic' and xtype='U')
        CREATE TABLE dim_topic (
            id INT IDENTITY(1,1) PRIMARY KEY,
            topic_name NVARCHAR(255),
            topic_keywords NVARCHAR(MAX),
            mistral_title NVARCHAR(500),
            mistral_severity NVARCHAR(50),
            mistral_summary NVARCHAR(MAX),
            mistral_root_cause NVARCHAR(MAX),
            lda_coherence FLOAT
        );
        """)

        # --- Fact Table: Logs ---
        cursor.execute("""
        IF NOT EXISTS (SELECT * FROM sysobjects WHERE name='fact_logs' and xtype='U')
        CREATE TABLE fact_logs (
            id INT IDENTITY(1,1) PRIMARY KEY,
            datetime_id INT FOREIGN KEY REFERENCES dim_datetime(id),
            server_id INT FOREIGN KEY REFERENCES dim_server(id),
            actor_id INT FOREIGN KEY REFERENCES dim_actor(id),
            log_type_id INT FOREIGN KEY REFERENCES dim_log_type(id),
            topic_id INT FOREIGN KEY REFERENCES dim_topic(id),
            log_level NVARCHAR(100),
            message NVARCHAR(MAX)
        );
        """)

        db_connection.commit()

        # --- Verify message column type and adjust if needed (legacy NTEXT -> NVARCHAR(MAX)) ---
        cursor.execute("""
        SELECT system_type_id
        FROM sys.columns
        WHERE object_id = OBJECT_ID('fact_logs')
          AND name = 'message';
        """)
        col_type = cursor.fetchone()
        if col_type and col_type[0] == 99:  # 99 = NTEXT
            print("[!] Detected NTEXT column for fact_logs.message. Converting to NVARCHAR(MAX)...")
            try:
                cursor.execute("ALTER TABLE fact_logs ALTER COLUMN message NVARCHAR(MAX);")
                db_connection.commit()
                print("[*] Conversion complete.")
            except Exception as conv_err:
                print(f"[!] Conversion failed: {conv_err}")
        else:
            print("[*] fact_logs.message is already NVARCHAR(MAX).")

        # --- Add computed hash column for message if not exists ---
        # Use HASHBYTES over message column in T-SQL (valid on NVARCHAR). Persisted and indexed for fast lookup.
        cursor.execute("""
        IF NOT EXISTS (
            SELECT * FROM sys.columns
            WHERE object_id = OBJECT_ID('fact_logs')
              AND name = 'message_hash'
        )
        BEGIN
            ALTER TABLE fact_logs
            ADD message_hash AS CAST(HASHBYTES('SHA2_256', message) AS BINARY(32)) PERSISTED;
        END
        """)
        db_connection.commit()

        # --- Add topic_id column to existing fact_logs tables (migration for topic analysis) ---
        cursor.execute("""
        IF NOT EXISTS (
            SELECT * FROM sys.columns
            WHERE object_id = OBJECT_ID('fact_logs')
              AND name = 'topic_id'
        )
        BEGIN
            ALTER TABLE fact_logs
            ADD topic_id INT FOREIGN KEY REFERENCES dim_topic(id);
            PRINT '[*] Added topic_id column to fact_logs for ERROR log topic analysis';
        END
        ELSE
        BEGIN
            PRINT '[*] topic_id column already exists in fact_logs';
        END
        """)
        db_connection.commit()

        # --- Create index on dedup columns + hash ---
        cursor.execute("""
        IF NOT EXISTS (
            SELECT name
            FROM sys.indexes
            WHERE name = 'IX_fact_logs_dedup_hash'
              AND object_id = OBJECT_ID('fact_logs')
        )
        CREATE NONCLUSTERED INDEX IX_fact_logs_dedup_hash
        ON fact_logs (datetime_id, log_type_id, log_level, message_hash);
        """)
        db_connection.commit()

        # --- Create index on topic_id for faster ERROR log analysis ---
        cursor.execute("""
        IF NOT EXISTS (
            SELECT name
            FROM sys.indexes
            WHERE name = 'IX_fact_logs_topic_level'
              AND object_id = OBJECT_ID('fact_logs')
        )
        CREATE NONCLUSTERED INDEX IX_fact_logs_topic_level
        ON fact_logs (log_level, topic_id);
        """)
        db_connection.commit()

        # --- dim_topic table ready for dynamic topic generation ---
        print("[*] dim_topic table ready for AI-driven topic discovery")

        print("[*] Star schema tables are ready, column types verified, and indexes applied.")

        cursor.close()
    except Exception as e:
        print(f"[!] FATAL: Could not connect to SQL Server or create schema: {e}")
        exit()

def parse_log_event(full_event_string, server_type):
    server_type = server_type.lower()
    lines = full_event_string.strip().split('\n')
    if not lines:
        return {'timestamp': None, 'log_level': 'UNKNOWN', 'message': ''}

    if server_type == 'oracle':
        timestamp_str = lines[0]
        message = "\n".join(lines[1:]).strip()
        log_level = 'INFO'
        if 'warning:' in message.lower() or 'time drift' in message.lower():
            log_level = 'WARNING'
        elif 'error:' in message.lower() or 'ora-' in message.lower() or 'failed' in message.lower():
            log_level = 'ERROR'
        elif re.search(r'^\w+\s*=.*', message, re.MULTILINE):
            log_level = 'CONFIG'
        elif 'alter database' in message.lower() or 'completed:' in message.lower() or 'successful mount' in message.lower():
            log_level = 'ACTION'
        return {'timestamp': timestamp_str, 'log_level': log_level, 'message': message}

    elif server_type == 'postgresql':
        first_line = lines[0]
        # Flexible regex: allow milliseconds and optional extra fields before level
        match = re.match(r'^(\d{4}-\d{2}-\d{2}\s\d{2}:\d{2}:\d{2}(?:\.\d*)?)\s*.*?(\w+):\s*(.*)', first_line, re.DOTALL)
        if not match:
            return {'timestamp': None, 'log_level': 'UNKNOWN', 'message': full_event_string}
        timestamp_str, raw_level, message = match.groups()
        other_lines = "\n".join(lines[1:]).strip()
        if other_lines:
            message += "\n" + other_lines
        return {'timestamp': timestamp_str, 'log_level': raw_level.upper(), 'message': message}

    elif server_type == 'sqlserver':
        first_line = lines[0]
        match = re.match(r'^(\d{2}/\d{2}/\d{4} \d{2}:\d{2}:\d{2}),[^,]+,[^,]+,(.*)', first_line)
        if not match:
            return {'timestamp': None, 'log_level': 'UNKNOWN', 'message': full_event_string}
        timestamp_str, message = match.groups()
        log_level = 'INFO'
        msg_lower = message.lower()
        if 'error' in msg_lower or 'failed' in msg_lower:
            log_level = 'ERROR'
        elif 'warning' in msg_lower:
            log_level = 'WARNING'
        elif 'recovery' in msg_lower or 'started' in msg_lower:
            log_level = 'ACTION'
        other_lines = "\n".join(lines[1:]).strip()
        if other_lines:
            message += "\n" + other_lines
        return {'timestamp': timestamp_str, 'log_level': log_level, 'message': message}

    return {'timestamp': None, 'log_level': 'UNKNOWN', 'message': full_event_string}

def simplify_log_level(raw_level):
    raw_level = raw_level.upper()
    if 'AUDIT' in raw_level:
        return 'AUDIT'
    elif raw_level in ['ERROR', 'FATAL', 'PANIC']:
        return 'ERROR'
    elif raw_level in ['WARNING', 'NOTICE']:
        return 'WARNING'
    elif raw_level == 'ACTION':
        return 'ACTION'
    else:
        return 'INFO'

def get_or_create_datetime_id(cursor, dt):
    cursor.execute("SELECT id FROM dim_datetime WHERE full_datetime = CAST(? AS DATETIME2(3))", dt)
    result = cursor.fetchone()
    if result:
        return result[0]
    cursor.execute("""
        INSERT INTO dim_datetime (full_datetime, year, month, day, hour, minute, second, weekday)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
    """, (dt, dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, dt.strftime('%A')))
    cursor.execute("SELECT @@IDENTITY")
    return int(cursor.fetchone()[0])

def get_or_create_server_id(cursor, server_id, server_type):
    cursor.execute("SELECT id FROM dim_server WHERE server_id = ? AND server_type = ?", (server_id, server_type))
    result = cursor.fetchone()
    if result:
        return result[0]
    cursor.execute("INSERT INTO dim_server (server_id, server_type) VALUES (?, ?)", (server_id, server_type))
    cursor.execute("SELECT @@IDENTITY")
    return int(cursor.fetchone()[0])

def get_or_create_actor_id(cursor, actor_name):
    cursor.execute("SELECT id FROM dim_actor WHERE actor_name = ?", (actor_name,))
    result = cursor.fetchone()
    if result:
        return result[0]
    cursor.execute("INSERT INTO dim_actor (actor_name) VALUES (?)", (actor_name,))
    cursor.execute("SELECT @@IDENTITY")
    return int(cursor.fetchone()[0])

def get_or_create_log_type_id(cursor, log_type):
    cursor.execute("SELECT id FROM dim_log_type WHERE type_name = ?", (log_type,))
    result = cursor.fetchone()
    if result:
        return result[0]
    cursor.execute("INSERT INTO dim_log_type (type_name) VALUES (?)", (log_type,))
    cursor.execute("SELECT @@IDENTITY")
    return int(cursor.fetchone()[0])

def _sqlserver_nvarch_hash(msg: str) -> bytes:
    """Compute SHA-256 like SQL Server HASHBYTES('SHA2_256', NVARCHAR). NVARCHAR uses UCS-2/UTF-16LE."""
    return hashlib.sha256(msg.encode('utf-16le')).digest()

def send_batch_to_sql_server():
    global log_batch
    with batch_lock:
        if not log_batch:
            return
        batch_to_send = log_batch.copy()
        log_batch.clear()

    cursor = None
    try:
        cursor = db_connection.cursor()

        # We'll collect enriched records with the dim IDs we need
        enriched = []
        # Unique keys we will check in DB for existence (only non-audit)
        # We use message_hash bytes to leverage index and avoid HASHBYTES on parameters.
        keys_to_check = []       # list of (dt_id, log_type_id, log_level, message_hash_bytes)
        keys_seen = set()

        # First: compute/get all dim IDs (datetime, server, actor, log_type)
        for rec in batch_to_send:
            try:
                dt_id = get_or_create_datetime_id(cursor, rec['event_datetime'])
                srv_id = get_or_create_server_id(cursor, rec['server_id'], rec['server_type'])
                actor_id = get_or_create_actor_id(cursor, rec['actor'])
                log_type_id = get_or_create_log_type_id(cursor, rec['log_type'])
                msg_hash = _sqlserver_nvarch_hash(rec['message'])

                key = (dt_id, log_type_id, rec['log_level'], msg_hash)
                enriched.append({
                    'dt_id': dt_id,
                    'srv_id': srv_id,
                    'actor_id': actor_id,
                    'log_type_id': log_type_id,
                    'log_level': rec['log_level'],
                    'message': rec['message'],
                    'message_hash': msg_hash,
                    'orig_log_type': rec['log_type']
                })

                # Only non-audit should be considered for deduplication
                if not rec['log_type'].upper().startswith("AUDIT"):
                    if key not in keys_seen:
                        keys_seen.add(key)
                        keys_to_check.append(key)

            except Exception as row_error:
                print(f"[!] FAILED preparing one row (dim lookups): {row_error}")

        # If there are keys to check, query DB once (chunk if too many)
        existing_keys = set()
        if keys_to_check:
            CHUNK = 200
            for i in range(0, len(keys_to_check), CHUNK):
                chunk = keys_to_check[i:i+CHUNK]
                where_clauses = []
                params = []
                for (dt_id, log_type_id, log_level, msg_hash) in chunk:
                    where_clauses.append("(datetime_id = ? AND log_type_id = ? AND log_level = ? AND message_hash = ?)")
                    params.extend([dt_id, log_type_id, log_level, pyodbc.Binary(msg_hash)])
                sql = "SELECT DISTINCT datetime_id, log_type_id, log_level, message_hash FROM fact_logs WHERE " + " OR ".join(where_clauses)
                cursor.execute(sql, params)
                for row in cursor.fetchall():
                    existing_keys.add((row[0], row[1], row[2], bytes(row[3])))

        # Now do updates / inserts
        insert_query = """
            INSERT INTO fact_logs (datetime_id, server_id, actor_id, log_type_id, log_level, message)
            VALUES (?, ?, ?, ?, ?, ?);
        """
        update_query = """
            UPDATE fact_logs
            SET server_id = ?
            WHERE datetime_id = ? AND log_type_id = ? AND log_level = ? AND message_hash = ?;
        """

        insert_count = 0
        update_count = 0

        for rec in enriched:
            try:
                key = (rec['dt_id'], rec['log_type_id'], rec['log_level'], rec['message_hash'])
                if not rec['orig_log_type'].upper().startswith("AUDIT") and key in existing_keys:
                    # Key existed before this batch -> update its server_id
                    cursor.execute(update_query, (
                        rec['srv_id'],
                        rec['dt_id'], rec['log_type_id'], rec['log_level'],
                        pyodbc.Binary(rec['message_hash'])
                    ))
                    update_count += cursor.rowcount if cursor.rowcount is not None else 1
                else:
                    # Insert new row
                    cursor.execute(insert_query, (
                        rec['dt_id'], rec['srv_id'], rec['actor_id'],
                        rec['log_type_id'], rec['log_level'], rec['message']
                    ))
                    insert_count += 1

            except Exception as row_error:
                print(f"[!] FAILED to insert/update one row in fact_logs: {row_error}")

        db_connection.commit()
        if insert_count > 0:
            print(f"[*] Inserted {insert_count} new log(s) into fact_logs.")
        if update_count > 0:
            print(f"[*] Updated server_id for {update_count} existing log(s).")

    except Exception as e:
        print(f"[!] A general error occurred during batch insertion: {e}")
    finally:
        if cursor:
            cursor.close()

def batch_manager():
    while True:
        time.sleep(MAX_BATCH_TIME)
        send_batch_to_sql_server()

def process_message(channel, method, properties, body):
    global log_batch
    try:
        message_data = json.loads(body.decode('utf-8'))
        log_line_content = message_data.get('logLine', '')
        log_type = message_data.get('logType', 'SERVER')

        if not log_line_content:
            channel.basic_ack(delivery_tag=method.delivery_tag)
            return

        event_datetime_str = None
        parsed_message = ""
        raw_log_level = "INFO"

        if log_type.startswith("AUDIT"):
            event_datetime_str = message_data.get('timestamp')
            parsed_message = log_line_content
            raw_log_level = log_type
        elif log_type == "SERVER":
            parsed_data = parse_log_event(log_line_content, message_data.get('serverType', ''))
            event_datetime_str = parsed_data.get('timestamp')
            parsed_message = parsed_data.get('message', '')
            raw_log_level = parsed_data.get('log_level', 'INFO')

        if event_datetime_str:
            event_dt = pd.to_datetime(event_datetime_str)
            simplified_level = simplify_log_level(raw_log_level)

            db_record = {
                "server_id": message_data.get('serverId', 'Unknown'),
                "server_type": message_data.get('serverType', 'Unknown'),
                "log_level": simplified_level,
                "event_datetime": event_dt,
                "message": parsed_message,
                "actor": message_data.get('actor', 'SYSTEM'),
                "log_type": log_type,
            }
            with batch_lock:
                log_batch.append(db_record)
                if len(log_batch) >= MAX_BATCH_SIZE:
                    send_batch_to_sql_server()
        else:
            print(f"[!] Discarding log for server '{message_data.get('serverId')}' due to invalid timestamp. LogType: {log_type}")

        channel.basic_ack(delivery_tag=method.delivery_tag)
    except Exception as e:
        print(f"[!] Error processing message: {e}")
        channel.basic_nack(delivery_tag=method.delivery_tag, requeue=False)

def start_consumer():
    connection = None
    while True:
        try:
            print(" [*] Trying to connect to RabbitMQ...")
            connection = pika.BlockingConnection(pika.ConnectionParameters(host=RABBITMQ_HOST))
            channel = connection.channel()
            channel.queue_declare(queue=QUEUE_NAME, durable=True)
            print(f" [*] Connected! Waiting for logs to push to SQL Server. To exit press CTRL+C")
            channel.basic_consume(queue=QUEUE_NAME, on_message_callback=process_message)
            channel.start_consuming()
        except pika.exceptions.AMQPConnectionError as e:
            print(f" [!] Connection failed: {e}. Retrying in 5 seconds...")
            time.sleep(5)
        except KeyboardInterrupt:
            print("\n [*] Consumer stopped. Sending final batch...")
            send_batch_to_sql_server()
            if connection:
                connection.close()
            break
        except Exception as e:
            print(f" [!] An unexpected error occurred: {e}. Restarting consumer...")
            if connection:
                connection.close()
            time.sleep(5)

if __name__ == '__main__':
    initialize_database()
    manager_thread = Thread(target=batch_manager, daemon=True)
    manager_thread.start()
    start_consumer()
    if db_connection:
        db_connection.close()
        print("[*] SQL Server connection closed.")