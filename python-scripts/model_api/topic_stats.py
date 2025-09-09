#!/usr/bin/env python3
"""
Simple topic statistics endpoint
"""

import os
import json
import logging
from datetime import datetime
import pyodbc
from flask import Flask, jsonify

app = Flask(__name__)

# Database configuration
DB_SERVER = os.environ.get('DB_SERVER', 'sqlserver')
DB_NAME = os.environ.get('DB_NAME', 'log_analysis_dw')
DB_USER = os.environ.get('DB_USER', 'sa')
DB_PASSWORD = os.environ.get('DB_PASSWORD', 'YourStrong!Password123')

def get_db():
    conn_str = (
        f'DRIVER={{ODBC Driver 17 for SQL Server}};SERVER={DB_SERVER};DATABASE={DB_NAME};'
        f'UID={DB_USER};PWD={DB_PASSWORD};TrustServerCertificate=yes'
    )
    return pyodbc.connect(conn_str)

@app.route('/api/topic-distribution', methods=['GET'])
def get_topic_distribution():
    """
    Get current topic distribution for ERROR logs
    """
    try:
        conn = get_db()
        cursor = conn.cursor()
        
        # Get topic distribution
        cursor.execute("""
            SELECT 
                dt.id,
                dt.topic_name,
                dt.mistral_title,
                dt.mistral_severity,
                COUNT(fl.id) as log_count,
                dt.lda_coherence
            FROM dim_topic dt
            LEFT JOIN fact_logs fl ON dt.id = fl.topic_id AND fl.log_level = 'ERROR'
            GROUP BY dt.id, dt.topic_name, dt.mistral_title, dt.mistral_severity, dt.lda_coherence
            ORDER BY dt.id
        """)
        
        results = cursor.fetchall()
        topics = []
        total_logs = 0
        
        for row in results:
            topic_data = {
                'id': row[0],
                'name': row[1],
                'title': row[2],
                'severity': row[3],
                'log_count': row[4],
                'coherence': row[5]
            }
            topics.append(topic_data)
            total_logs += row[4]
        
        # Add percentage distribution
        for topic in topics:
            if total_logs > 0:
                topic['percentage'] = round((topic['log_count'] / total_logs) * 100, 1)
            else:
                topic['percentage'] = 0
        
        cursor.close()
        conn.close()
        
        return jsonify({
            'status': 'success',
            'total_logs': total_logs,
            'topics': topics,
            'timestamp': datetime.now().isoformat()
        }), 200
        
    except Exception as e:
        return jsonify({
            'status': 'error',
            'message': f'Failed to get topic distribution: {str(e)}'
        }), 500

if __name__ == '__main__':
    app.run(host='0.0.0.0', port=5002, debug=False)
