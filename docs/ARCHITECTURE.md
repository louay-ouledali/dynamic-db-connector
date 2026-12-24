# How it is built

```mermaid
graph LR
    U[Web console<br/>Angular] --> B[Backend<br/>Spring Boot]
    B <--> D[(Your databases<br/>MySQL, PostgreSQL,<br/>SQL Server, Oracle)]
    B --> R[Redis<br/>cache]
    B -- log lines --> Q[RabbitMQ]
    Q --> C[Log consumer<br/>Python]
    C --> W[(Data warehouse<br/>SQL Server)]
    B --> M[Error analysis<br/>Flask, LDA]
    M <--> W
    M -- hidden data --> O[LLM<br/>Ollama]
    W --> P[Power BI]
    P --> U
```

## The parts

| Part | Folder | What it does |
| --- | --- | --- |
| Web console | `frontend/` | The pages, served by Nginx |
| Backend | `dynamic-db-connector/` | Sign-in, connections, queries, transfers, log collection, email alerts |
| Log consumer | `python-scripts/log_consumer/` | Reads the queue, sorts each log line and stores it once in the warehouse |
| Error analysis | `python-scripts/model_api/` | Groups the errors, asks the LLM to explain them, answers the chat |

## The path of a log line

1. Every minute, the backend reads the new lines of each database log, from a local folder or over SSH.
2. It sends them to the `log_queue` queue in RabbitMQ.
3. The log consumer sorts them (server, user, type, level, time) and stores them in the warehouse, without duplicates.
4. When an administrator runs the analysis, LDA groups the lines of level `ERROR` into topics.
5. The LLM gives each topic a name, a severity and a likely cause.

## The warehouse

A star schema: one table of facts and five tables around it.

| Table | What it holds |
| --- | --- |
| `fact_logs` | One row per log line |
| `dim_datetime` | Date and time |
| `dim_server` | The server it came from |
| `dim_actor` | The user behind it |
| `dim_log_type` | The type of log |
| `dim_topic` | The topic found by the analysis, with its explanation |

## Data hiding

The LLM never needs to know who or which server a log is about. Before each prompt, `pseudonymizer.py` replaces the sensitive values with placeholders and moves the dates by a secret number of days. The answer is then changed back, so the reader sees the real values.

```
In the log         Login failed for jane.doe@example.org from 10.12.4.87 on 2026-10-03
Sent to the LLM    Login failed for EMAIL_001 from IP_001 on 2026-12-07
```

- The table of real values stays in memory and disappears after each answer.
- The order of the dates and the time between them stay the same, so the analysis still makes sense.
- For server logs it covers email addresses, IP and MAC addresses, internal server names, Windows account identifiers, user folders, phone numbers, dates, and names written after a title such as Mr or Dr.
- It works with rules, so it can miss a name written in the middle of a sentence. A list of names to always hide can be given with `PSEUDO_KNOWN_FILE`, a JSON file such as `{"CLIENT": ["Acme"]}`.
- The file has no dependencies, so it can be used in any other Python project.

Its tests run with `python -m pytest tests -q` from `python-scripts/model_api`.

## Security

- Sign-in with JWT, valid for 24 hours, and two roles: user and administrator. The backend checks the role before each action.
- Passwords of the console accounts are hashed with BCrypt.
- The SQL explorer only accepts a single `SELECT`. Anything else is refused and written to the audit log.
