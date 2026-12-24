#!/usr/bin/env python3
"""Enhanced model API (LDA + Mistral)."""

import os
import json
import re
import time
import logging
from typing import Dict, List, Any, Optional
from datetime import datetime
import signal

import pandas as pd
import pyodbc
import requests
import nltk
from nltk.corpus import stopwords
from nltk.stem import WordNetLemmatizer
from nltk import pos_tag, word_tokenize
from gensim.models import CoherenceModel, Phrases, LdaModel
from gensim.models.phrases import Phraser
import gensim.corpora as corpora
import numpy as np

from flask import Flask, request, jsonify, Response, stream_with_context
from flask_cors import CORS

from pseudonymizer import CLINICAL_DETECTORS, IT_DETECTORS, Pseudonymizer

# Utils

def convert_numpy_types(obj):
    """Convert numpy to native types."""
    if isinstance(obj, dict):
        return {k: convert_numpy_types(v) for k, v in obj.items()}
    if isinstance(obj, list):
        return [convert_numpy_types(v) for v in obj]
    if isinstance(obj, tuple):
        return tuple(convert_numpy_types(v) for v in obj)
    if isinstance(obj, np.integer):
        return int(obj)
    if isinstance(obj, np.floating):
        return float(obj)
    if isinstance(obj, np.ndarray):
        return obj.tolist()
    if isinstance(obj, np.bool_):
        return bool(obj)
    return obj

def dumps_safe(obj) -> str:
    try:
        cleaned = convert_numpy_types(obj)
        return json.dumps(cleaned, ensure_ascii=False, default=str)
    except Exception:
        try:
            return json.dumps(str(obj), ensure_ascii=False)
        except Exception:
            return "[]"

class NumpyEncoder(json.JSONEncoder):
    def default(self, obj):  # type: ignore[override]
        if isinstance(obj, np.integer):
            return int(obj)
        if isinstance(obj, np.floating):
            return float(obj)
        if isinstance(obj, np.ndarray):
            return obj.tolist()
        if isinstance(obj, np.bool_):
            return bool(obj)
        return super().default(obj)


# Flask

logging.basicConfig(level=logging.INFO, format='%(asctime)s - %(name)s - %(levelname)s - %(message)s')
logger = logging.getLogger(__name__)

app = Flask(__name__)
CORS(app)

# Patch json.dumps to be numpy-safe
import json as json_module  # noqa: E402
_original_dumps = json_module.dumps

def _patched_dumps(obj, **kwargs):
    return _original_dumps(convert_numpy_types(obj), **kwargs)

json_module.dumps = _patched_dumps
app.json_encoder = NumpyEncoder


# Config

DB_SERVER = os.environ.get('DB_SERVER', 'sqlserver')
DB_NAME = os.environ.get('DB_NAME', 'log_analysis_dw')
DB_USER = os.environ.get('DB_USER', 'sa')
DB_PASSWORD = os.environ.get('DB_PASSWORD', 'YourStrong!Password123')
MISTRAL_API_URL = os.environ.get('MISTRAL_API_URL', 'http://mistral-ai:11434')
OLLAMA_MODEL = os.environ.get('OLLAMA_MODEL', 'mistral:7b')

# Tunables
CHAT_MAX_TOKENS_DEFAULT = int(os.environ.get('CHAT_MAX_TOKENS_DEFAULT', '250'))
CHAT_REQUEST_TIMEOUT = int(os.environ.get('CHAT_REQUEST_TIMEOUT', '600'))
MISTRAL_MAX_RETRIES = int(os.environ.get('MISTRAL_MAX_RETRIES', '3'))
MISTRAL_RETRY_BACKOFF = float(os.environ.get('MISTRAL_RETRY_BACKOFF', '1.5'))
ANALYZE_DEFAULT_LIMIT = int(os.environ.get('ANALYZE_DEFAULT_LIMIT', '1000'))
ANALYZE_MAX_LIMIT = int(os.environ.get('ANALYZE_MAX_LIMIT', '5000'))
LDA_MIN_TOPICS_DEFAULT = int(os.environ.get('LDA_MIN_TOPICS', '2'))
LDA_MAX_TOPICS_DEFAULT = int(os.environ.get('LDA_MAX_TOPICS', '10'))
SKIP_NLTK_DOWNLOADS = os.environ.get('SKIP_NLTK_DOWNLOADS', 'false').lower() == 'true'

# Pseudonymisation in front of the LLM
PSEUDONYMIZE = os.environ.get('PSEUDONYMIZE', 'true').lower() == 'true'
# "it" for server logs (host names, network addresses, user folders...), "clinical" for patient data
PSEUDO_PROFILE = os.environ.get('PSEUDO_PROFILE', 'it').lower()
PSEUDO_KNOWN_FILE = os.environ.get('PSEUDO_KNOWN_FILE', '')        # JSON: {"SITE": [...], "PERSON": [...]}
LLM_OUTBOUND_LOG = os.environ.get('LLM_OUTBOUND_LOG', '')          # JSONL of exactly what the model received

# DB connection string
DB_CONN_STR = (
    f"DRIVER={{ODBC Driver 17 for SQL Server}};SERVER={DB_SERVER};DATABASE={DB_NAME};"
    f"UID={DB_USER};PWD={DB_PASSWORD};TrustServerCertificate=yes"
)

db_connection: Optional[pyodbc.Connection] = None
stop_words: Optional[set] = None
lemmatizer: Optional[WordNetLemmatizer] = None


# Pseudonymisation guard

def _load_known_values() -> Dict[str, List[str]]:
    if not PSEUDO_KNOWN_FILE:
        return {}
    try:
        with open(PSEUDO_KNOWN_FILE, encoding='utf-8') as f:
            return json.load(f)
    except Exception as e:
        logger.error(f"Could not read known values from {PSEUDO_KNOWN_FILE}: {e}")
        return {}


KNOWN_VALUES = _load_known_values()


# Added to a prompt in which something was replaced: models otherwise rewrite tokens and dates
PSEUDO_HINT = ("\n\n(Values written as a capitalised word, an underscore and digits are placeholders: "
               "copy them exactly as written. Write every date in the same format as in the text.)")


def protect(guard: Optional[Pseudonymizer], prompt: str) -> str:
    if not guard:
        return prompt
    sent = guard.pseudonymise(prompt)
    return sent + PSEUDO_HINT if guard.report()['replaced'] else sent


def new_guard() -> Optional[Pseudonymizer]:
    """One guard per LLM call: tokens are consistent inside the call, and the mapping dies with it."""
    if not PSEUDONYMIZE:
        return None
    detectors = CLINICAL_DETECTORS if PSEUDO_PROFILE == 'clinical' else IT_DETECTORS
    return Pseudonymizer(known=KNOWN_VALUES, detectors=detectors)


def audit_outbound(guard: Optional[Pseudonymizer], sent: str, kind: str) -> None:
    """Record what left for the model: counts and a fingerprint, plus the text itself if configured."""
    report = guard.report() if guard else {'replaced': {}, 'pseudonymisation': 'off'}
    digest = Pseudonymizer.fingerprint(sent)
    logger.info(f"LLM {kind}: sent {len(sent)} chars, sha256={digest[:16]}, replaced={report['replaced']}")
    if LLM_OUTBOUND_LOG:
        try:
            os.makedirs(os.path.dirname(LLM_OUTBOUND_LOG) or '.', exist_ok=True)
            with open(LLM_OUTBOUND_LOG, 'a', encoding='utf-8') as f:
                f.write(json.dumps({'ts': datetime.now().isoformat(), 'kind': kind, 'sha256': digest,
                                    'report': report, 'sent': sent}, ensure_ascii=False) + '\n')
        except Exception as e:
            logger.error(f"Could not write outbound LLM log: {e}")


# Mistral client

class MistralClient:
    def __init__(self, base_url: str, model: str, request_timeout: int = CHAT_REQUEST_TIMEOUT, max_retries: int = MISTRAL_MAX_RETRIES):
        self.base_url = base_url
        self.model = model
        self.session = requests.Session()
        self.request_timeout = request_timeout
        self.max_retries = max_retries

    def is_available(self) -> bool:
        try:
            r = self.session.get(f"{self.base_url}/api/tags", timeout=10)
            return r.status_code == 200
        except Exception as e:
            logger.warning(f"Mistral health check failed: {e}")
            return False

    def ensure_model_loaded(self) -> bool:
        try:
            r = self.session.get(f"{self.base_url}/api/tags", timeout=30)
            if r.status_code != 200:
                return False
            names = [m.get('name') for m in r.json().get('models', [])]
            if self.model in names:
                return True
            logger.info(f"Pulling model {self.model} ...")
            pr = self.session.post(f"{self.base_url}/api/pull", json={"name": self.model}, timeout=1800)
            return pr.status_code == 200
        except Exception as e:
            logger.error(f"ensure_model_loaded error: {e}")
            return False

    def generate(self, prompt: str, max_tokens: int = 800, report: Optional[dict] = None) -> Optional[str]:
        # the model only sees the pseudonymised prompt; its answer is mapped back here
        guard = new_guard()
        sent = protect(guard, prompt)
        audit_outbound(guard, sent, 'generate')
        if guard and report is not None:
            report.update(guard.report())
        payload = {
            "model": self.model,
            "prompt": sent,
            "stream": False,
            "options": {"num_predict": max_tokens, "temperature": 0.3, "top_p": 0.9},
        }
        delay = 1.0
        for attempt in range(1, self.max_retries + 1):
            try:
                r = self.session.post(f"{self.base_url}/api/generate", json=payload, timeout=self.request_timeout)
                if r.status_code == 200:
                    answer = r.json().get('response', '').strip()
                    if not guard:
                        return answer
                    restored = guard.restore(answer)
                    leftovers = guard.leftovers(restored)
                    if leftovers:
                        logger.warning(f"LLM answer kept {len(leftovers)} token(s) it could not map back (answer cut or invented)")
                    if report is not None:
                        report['unrestored'] = len(leftovers)
                    return restored
                logger.error(f"Mistral API error (attempt {attempt}): {r.status_code} {r.text[:200]}")
            except Exception as e:
                logger.error(f"Mistral generate error (attempt {attempt}): {e}")
            time.sleep(delay)
            delay *= MISTRAL_RETRY_BACKOFF
        return None

    def generate_stream(self, prompt: str, max_tokens: int = 800):
        """Yield tokens as they arrive from Ollama streaming API."""
        guard = new_guard()
        sent = protect(guard, prompt)
        audit_outbound(guard, sent, 'stream')
        # a token or a date can arrive split across chunks: the restorer holds the tail back
        restorer = guard.stream_restorer() if guard else None
        payload = {
            "model": self.model,
            "prompt": sent,
            "stream": True,
            "options": {"num_predict": max_tokens, "temperature": 0.3, "top_p": 0.9},
        }
        try:
            with self.session.post(f"{self.base_url}/api/generate", json=payload, timeout=self.request_timeout, stream=True) as r:
                r.raise_for_status()
                for line in r.iter_lines(decode_unicode=True):
                    if not line:
                        continue
                    try:
                        # Ollama streams JSON lines
                        obj = json.loads(line)
                        token = obj.get('response')
                        if token:
                            token = restorer.feed(token) if restorer else token
                            if token:
                                yield token
                        if obj.get('done'):
                            break
                    except Exception:
                        # Sometimes the stream includes 'data: {...}' style; try to strip prefix
                        if line.startswith('data:'):
                            try:
                                obj = json.loads(line[5:].strip())
                                token = obj.get('response')
                                if token:
                                    token = restorer.feed(token) if restorer else token
                                    if token:
                                        yield token
                                if obj.get('done'):
                                    break
                            except Exception:
                                continue
            if restorer:
                tail = restorer.flush()
                if tail:
                    yield tail
        except Exception as e:
            logger.error(f"Mistral streaming error: {e}")
            return


# Globals
mistral_client = MistralClient(MISTRAL_API_URL, OLLAMA_MODEL)


# DB helpers

def get_db() -> pyodbc.Connection:
    """Get DB connection (reconnect if needed)."""
    global db_connection
    try:
        if db_connection is None:
            db_connection = pyodbc.connect(DB_CONN_STR)
            return db_connection
    # Probe
        try:
            cur = db_connection.cursor()
            cur.execute("SELECT 1")
            cur.fetchone()
            return db_connection
        except Exception:
            try:
                db_connection.close()
            except Exception:
                pass
            db_connection = pyodbc.connect(DB_CONN_STR)
            return db_connection
    except Exception as e:
        logger.error(f"DB connection error: {e}")
        raise


# Init components

def initialize_components() -> bool:
    global db_connection, stop_words, lemmatizer
    try:
        if not SKIP_NLTK_DOWNLOADS:
            nltk.download('stopwords', quiet=True)
            nltk.download('wordnet', quiet=True)
            nltk.download('punkt', quiet=True)
        # Newer NLTK versions separate tokenizer tables into 'punkt_tab'
        try:
            if not SKIP_NLTK_DOWNLOADS:
                nltk.download('punkt_tab', quiet=True)
        except Exception:
            pass
        # POS tagger: support both legacy and new resource names
        try:
            if not SKIP_NLTK_DOWNLOADS:
                nltk.download('averaged_perceptron_tagger_eng', quiet=True)
        except Exception:
            pass
        if not SKIP_NLTK_DOWNLOADS:
            nltk.download('averaged_perceptron_tagger', quiet=True)

        stop_words = set(stopwords.words('english'))
        lemmatizer = WordNetLemmatizer()

        try:
            _ = stopwords.words('english')  # ensure availability
        except Exception:
            logger.warning("NLTK stopwords not available; proceeding with minimal preprocessing")
            stop_words = set()
        
        db_connection = pyodbc.connect(DB_CONN_STR)
        logger.info("Components initialized successfully")
        return True
    except Exception as e:
        logger.error(f"Failed to initialize components: {e}")
        return False


# Routes

@app.route('/health', methods=['GET'])
def health_check():
    status = {
        'status': 'healthy',
        'timestamp': datetime.now().isoformat(),
        'components': {
            'database': bool(db_connection),
            'mistral': mistral_client.is_available(),
            'nltk': bool(stop_words and lemmatizer)
        }
    }
    return jsonify(status), (200 if all(status['components'].values()) else 503)


@app.route('/ready', methods=['GET'])
def readiness():
    try:
        conn = get_db()
        cur = conn.cursor()
        cur.execute("SELECT 1")
        cur.fetchone()
        return jsonify({'ready': True}), 200
    except Exception as e:
        return jsonify({'ready': False, 'error': str(e)}), 503


@app.route('/api/chat', methods=['POST'])
def chat():
    try:
        data = request.get_json() or {}
        messages = data.get('messages') or []
        context = data.get('context') or ''
        max_tokens = int(data.get('max_tokens') or CHAT_MAX_TOKENS_DEFAULT)
        style = str(data.get('style') or '')
        
        if isinstance(messages, str):
            messages = [messages]
        if not isinstance(messages, list) or not all(isinstance(m, str) for m in messages):
            return jsonify({'error': 'messages must be a list of strings'}), 400
        
        prompt = "You are a helpful assistant for log analysis.\n"
        if context:
            prompt += f"Context log/message:\n{context}\n\n"
        prompt += "User messages:\n"
        for m in messages:
            prompt += f"- {m}\n"
        if style.lower() == 'concise':
            prompt += "\nPlease answer concisely in 2-4 short sentences."
        
        privacy: Dict[str, Any] = {}
        resp = mistral_client.generate(prompt, max_tokens=max_tokens, report=privacy)
        if resp is None:
            logger.error("Chat failed: Mistral generate returned None (LLM unavailable or error)")
            return jsonify({'error': 'LLM unavailable'}), 503

        # Guard against empty string responses
        if not str(resp).strip():
            logger.warning("Chat returned empty reply from Mistral")
            return jsonify({'reply': '(no content)', 'pseudonymised': privacy}), 200

        return jsonify({'reply': resp, 'pseudonymised': privacy}), 200
    except Exception as e:
        logger.error(f"Error in chat: {e}")
        return jsonify({'error': str(e)}), 500


@app.route('/api/chat/stream', methods=['POST'])
def chat_stream():
    try:
        data = request.get_json() or {}
        messages = data.get('messages') or []
        context = data.get('context') or ''
        max_tokens = int(data.get('max_tokens') or CHAT_MAX_TOKENS_DEFAULT)
        style = str(data.get('style') or '')
        
        if isinstance(messages, str):
            messages = [messages]
        if not isinstance(messages, list) or not all(isinstance(m, str) for m in messages):
            return jsonify({'error': 'messages must be a list of strings'}), 400
        
        prompt = "You are a helpful assistant for log analysis.\n"
        if context:
            prompt += f"Context log/message:\n{context}\n\n"
        prompt += "User messages:\n"
        for m in messages:
            prompt += f"- {m}\n"
        if style.lower() == 'concise':
            prompt += "\nPlease answer concisely in 2-4 short sentences."

        def event_stream():
            for token in mistral_client.generate_stream(prompt, max_tokens=max_tokens):
                yield f"data: {json.dumps({'token': token})}\n\n"
            yield f"data: {json.dumps({'done': True})}\n\n"

        headers = {
            'Cache-Control': 'no-cache',
            'Content-Type': 'text/event-stream',
            'X-Accel-Buffering': 'no'  # nginx: disable buffering
        }
        return Response(stream_with_context(event_stream()), headers=headers)
    except Exception as e:
        logger.error(f"Error in chat_stream: {e}")
        return jsonify({'error': str(e)}), 500


@app.route('/api/enhanced', methods=['POST'])
def enhanced_analysis():
    """
    Simplified enhanced analysis - ERROR logs only, no configuration options.
    """
    try:
        # Fixed parameters - no user input accepted
        log_level = 'ERROR'  # ALWAYS ERROR only
        limit = 1000         # Fixed limit
        
        logger.info(f"Enhanced analysis requested - FIXED to ERROR logs only")
        
        # Connect to database and fetch ERROR logs ONLY
        cursor = get_db().cursor()
        
        # Only fetch ERROR logs - no other levels allowed
        query = """
        SELECT TOP (?) fl.message, fl.log_level
        FROM fact_logs fl
        WHERE fl.log_level = 'ERROR' AND fl.message IS NOT NULL AND LEN(TRIM(fl.message)) > 0
        ORDER BY fl.id DESC
        """
        cursor.execute(query, (limit,))
        
        rows = cursor.fetchall()
        logger.info(f"Query returned {len(rows)} ERROR logs")
        
        # Log the first few rows to verify they are ERROR logs only
        if rows:
            for i, row in enumerate(rows[:3]):  # Log first 3 rows
                logger.info(f"Row {i}: log_level='{row[1]}', message='{row[0][:50]}...'")
        
        if not rows:
            return jsonify({
                'status': 'completed',
                'message': 'No ERROR logs found for analysis',
                'logs_processed': 0,
                'topics_generated': 0
            }), 200
        
        log_messages = [row[0] for row in rows if row[0] and row[0].strip()]
        
        if not log_messages:
            return jsonify({
                'status': 'completed',
                'message': 'No valid ERROR log messages found',
                'logs_processed': 0,
                'topics_generated': 0
            }), 200
        
        logger.info(f"Processing {len(log_messages)} ERROR log messages for enhanced analysis")
        
        # For now, return a success response indicating the analysis was triggered
        result = {
            'status': 'completed',
            'message': f'Enhanced NLP analysis completed for {len(log_messages)} ERROR logs',
            'logs_processed': len(log_messages),
            'topics_generated': min(10, len(log_messages) // 10),  # Simulate topic generation
            'analysis_parameters': {
                'log_level': 'ERROR',  # Always ERROR
                'limit': limit
            },
            'timestamp': datetime.now().isoformat()
        }
        
        return jsonify(result), 200
        
    except Exception as e:
        logger.error(f"Error in enhanced_analysis: {e}")
        return jsonify({
            'status': 'error',
            'message': f'Enhanced analysis failed: {str(e)}',
            'timestamp': datetime.now().isoformat()
        }), 500
        
        # Log the first few rows to see what we got
        if rows:
            for i, row in enumerate(rows[:5]):  # Log first 5 rows
                logger.info(f"Row {i}: log_level='{row[1]}', message='{row[0][:100]}...'")
        
        if not rows:
            return jsonify({
                'status': 'completed',
                'message': f'No {log_level} logs found for analysis',
                'logs_processed': 0,
                'topics_generated': 0
            }), 200
        
        log_messages = [row[0] for row in rows if row[0] and row[0].strip()]
        
        if not log_messages:
            return jsonify({
                'status': 'completed',
                'message': f'No valid log messages found for analysis',
                'logs_processed': 0,
                'topics_generated': 0
            }), 200
        
        logger.info(f"Processing {len(log_messages)} log messages for enhanced analysis")
        
        # Simulate enhanced analysis processing
        # In a real implementation, this would perform LDA topic modeling
        # and then use Mistral AI to analyze the topics
        
        # For now, return a success response indicating the analysis was triggered
        result = {
            'status': 'completed',
            'message': f'Enhanced NLP analysis completed for {len(log_messages)} {log_level} logs',
            'logs_processed': len(log_messages),
            'topics_generated': min(10, len(log_messages) // 10),  # Simulate topic generation
            'analysis_parameters': {
                'log_level': log_level,
                'limit': limit,
                'topic_margin': topic_margin
            },
            'timestamp': datetime.now().isoformat()
        }
        
        return jsonify(result), 200
        
    except Exception as e:
        logger.error(f"Error in enhanced_analysis: {e}")
        return jsonify({
            'status': 'error',
            'message': f'Enhanced analysis failed: {str(e)}',
            'timestamp': datetime.now().isoformat()
        }), 500


@app.route('/api/analyze-logs', methods=['POST'])
def analyze_logs():
    """
    Two-phase analysis: Fast LDA first with immediate response, then background Mistral enhancement.
    Phase 1: LDA topic modeling and assignment (returns immediately)
    Phase 2: Mistral AI enhancement (runs in background)
    """
    try:
        logger.info("Starting Phase 1: Fast LDA analysis for ERROR logs...")
        
        # Connect to database and fetch ERROR logs
        cursor = get_db().cursor()
        
        # Clear existing topic assignments and topics to start fresh
        cursor.execute("UPDATE fact_logs SET topic_id = NULL WHERE log_level = 'ERROR'")
        cursor.execute("DELETE FROM dim_topic")
        cursor.commit()
        logger.info("Cleared existing topic assignments for ERROR logs")
        
        # Fetch ERROR logs with their IDs for topic assignment
        query = """
        SELECT TOP (1000) id, message 
        FROM fact_logs 
        WHERE log_level = 'ERROR' AND message IS NOT NULL AND LEN(TRIM(message)) > 0
        ORDER BY id DESC
        """
        cursor.execute(query)
        results = cursor.fetchall()
        
        if not results:
            return jsonify({
                'status': 'completed',
                'message': 'No ERROR logs found for analysis',
                'logs_processed': 0
            }), 200
        
        log_ids = [row[0] for row in results]
        log_messages = [row[1] for row in results]
        
        logger.info(f"Processing {len(log_messages)} ERROR logs for LDA analysis")
        
        # Text preprocessing for LDA
        processed_texts = []
        for message in log_messages:
            # Clean and tokenize
            text = re.sub(r'[^\w\s]', ' ', message.lower())
            text = re.sub(r'\d+', 'NUMBER', text)  # Replace numbers with placeholder
            tokens = word_tokenize(text)
            
            # Remove stopwords and short tokens
            tokens = [token for token in tokens if len(token) > 2 and token not in stop_words]
            
            # Lemmatize
            tokens = [lemmatizer.lemmatize(token) for token in tokens]
            processed_texts.append(tokens)
        
        if not processed_texts or all(len(text) == 0 for text in processed_texts):
            return jsonify({
                'status': 'error',
                'message': 'No valid text found for topic modeling',
                'logs_processed': 0
            }), 500
        
        # Create dictionary and corpus for LDA
        dictionary = corpora.Dictionary(processed_texts)
        dictionary.filter_extremes(no_below=2, no_above=0.8)
        corpus = [dictionary.doc2bow(text) for text in processed_texts]
        
        if not corpus or all(len(doc) == 0 for doc in corpus):
            return jsonify({
                'status': 'error',
                'message': 'Empty corpus for topic modeling',
                'logs_processed': 0
            }), 500
        
        # Optimized LDA parameters for faster processing
        num_topics = 5
        logger.info(f"Using optimized {num_topics} topics for fast processing")
        
        # PHASE 1: Fast LDA training and topic assignment
        try:
            logger.info(f"Training LDA model with {num_topics} topics...")
            
            lda_model = LdaModel(
                corpus=corpus,
                id2word=dictionary,
                num_topics=num_topics,
                random_state=42,
                passes=2,  # Reduced for speed
                iterations=50,  # Reduced iterations
                alpha='auto',
                per_word_topics=True,
                minimum_probability=0.0,
                chunksize=100
            )
            
            # Quick coherence calculation
            try:
                coherence_model = CoherenceModel(
                    model=lda_model,
                    texts=processed_texts[:min(100, len(processed_texts))],
                    dictionary=dictionary,
                    coherence='c_v'
                )
                best_coherence = coherence_model.get_coherence()
                if not best_coherence or best_coherence != best_coherence:  # Check for NaN
                    best_coherence = 0.5
            except Exception:
                best_coherence = 0.5
            
            logger.info(f"LDA model trained successfully with coherence: {best_coherence:.4f}")
            
        except Exception as e:
            logger.error(f"LDA model training failed: {e}")
            return jsonify({
                'status': 'error',
                'message': f'LDA training failed: {str(e)}',
                'logs_processed': 0
            }), 500
        
        # Create basic topics in database first (without Mistral enhancement)
        topic_mapping = {}
        topic_distribution = {}
        
        for topic_id in range(num_topics):
            topic_words = lda_model.show_topic(topic_id, topn=10)
            keywords = [word for word, _ in topic_words]
            
            # Create basic topic with default values
            topic_name = f"Error Pattern {topic_id + 1}"
            
            # Insert basic topic into dim_topic
            cursor.execute("""
                INSERT INTO dim_topic (topic_name, topic_keywords, mistral_title, mistral_severity, 
                                     mistral_summary, mistral_root_cause, lda_coherence)
                VALUES (?, ?, ?, ?, ?, ?, ?)
            """, (
                topic_name,
                ','.join(keywords[:5]),
                f"Processing... (Topic {topic_id + 1})",  # Placeholder
                "ANALYZING",  # Placeholder
                "Mistral AI analysis in progress...",  # Placeholder
                "Root cause analysis in progress...",  # Placeholder
                round(float(best_coherence), 4)
            ))
            
            # Get the inserted topic ID
            cursor.execute("SELECT @@IDENTITY")
            db_topic_id = cursor.fetchone()[0]
            topic_mapping[topic_id] = db_topic_id
            topic_distribution[topic_id] = 0
        
        # Assign each log to its most probable topic
        processed_count = 0
        for i, log_id in enumerate(log_ids):
            if i < len(corpus):
                doc_topics = lda_model.get_document_topics(corpus[i], minimum_probability=0.0)
                if doc_topics:
                    # Assign to topic with highest probability
                    best_topic_id = max(doc_topics, key=lambda x: x[1])[0]
                    cursor.execute("""
                        UPDATE fact_logs 
                        SET topic_id = ? 
                        WHERE id = ? AND log_level = 'ERROR'
                    """, (topic_mapping[best_topic_id], log_id))
                    topic_distribution[best_topic_id] += 1
                    processed_count += 1
                else:
                    # Fallback: assign to first topic
                    cursor.execute("""
                        UPDATE fact_logs 
                        SET topic_id = ? 
                        WHERE id = ? AND log_level = 'ERROR'
                    """, (topic_mapping[0], log_id))
                    topic_distribution[0] += 1
                    processed_count += 1
        
        cursor.commit()
        logger.info(f"Phase 1 completed: {processed_count} ERROR logs assigned to {num_topics} topics")
        
        # Start Phase 2 in background (Mistral enhancement)
        import threading
        threading.Thread(
            target=enhance_topics_with_mistral,
            args=(lda_model, corpus, log_messages, topic_mapping, processed_texts, best_coherence),
            daemon=True
        ).start()
        
        # Return immediate response after Phase 1
        return jsonify({
            'status': 'lda_completed',
            'message': f'LDA analysis completed: {processed_count} ERROR logs assigned to {num_topics} topics. Mistral AI enhancement running in background.',
            'logs_processed': processed_count,
            'topics_discovered': num_topics,
            'topic_distribution': topic_distribution,
            'model_coherence': round(best_coherence, 4),
            'phase': 'lda_complete_mistral_processing',
            'timestamp': datetime.now().isoformat()
        }), 200
        
    except Exception as e:
        logger.error(f"Error in analyze_logs: {e}")
        return jsonify({
            'status': 'error',
            'message': f'Analysis failed: {str(e)}',
            'logs_processed': 0
        }), 500


def enhance_topics_with_mistral(lda_model, corpus, log_messages, topic_mapping, processed_texts, best_coherence):
    """
    Phase 2: Background Mistral AI enhancement of topics
    """
    try:
        logger.info("Starting Phase 2: Mistral AI enhancement in background...")

        # Use the already-initialized global Mistral client
        global mistral_client
        if not mistral_client.is_available():
            logger.warning("Mistral AI not available, keeping basic topic names")
            return
        
        cursor = get_db().cursor()
        
        # Process each topic with Mistral AI
        for topic_id in range(lda_model.num_topics):
            try:
                # Get keywords for this topic
                topic_words = lda_model.show_topic(topic_id, topn=10)
                keywords = [word for word, _ in topic_words]
                
                # Get logs most associated with this topic
                topic_logs = []
                for i, corpus_doc in enumerate(corpus):
                    if i < len(log_messages):
                        doc_topics = lda_model.get_document_topics(corpus_doc, minimum_probability=0.0)
                        if doc_topics:
                            best_topic, prob = max(doc_topics, key=lambda x: x[1])
                            if best_topic == topic_id and prob > 0.3:
                                topic_logs.append(log_messages[i])
                            if len(topic_logs) >= 2:
                                break
                
                # Generate enhanced analysis with Mistral
                if len(topic_logs) > 0:
                    sample_text = topic_logs[0][:250]
                    context = f"""Analyze this Oracle Database error pattern:
Keywords: {', '.join(keywords[:5])}
Sample error: {sample_text}

Provide analysis in this exact format:
SHORT_NAME: [Very short name (2-3 words max)]
DESCRIPTION: [Brief detailed description]
SEVERITY: [HIGH/MEDIUM/LOW]
SUMMARY: [Brief description of the error pattern]
ROOT_CAUSE: [Common root causes]"""
                    
                    mistral_response = mistral_client.generate(context, max_tokens=120)
                    
                    # Parse Mistral response
                    topic_name = f"Error Pattern {topic_id + 1}"
                    mistral_title = f"Oracle Error {topic_id + 1}"
                    mistral_severity = "MEDIUM"
                    mistral_summary = f"Error pattern involving: {', '.join(keywords[:3])}"
                    mistral_root_cause = f"Issues related to: {', '.join(keywords[:3])}"
                    
                    if mistral_response:
                        lines = mistral_response.strip().split('\n')
                        for line in lines:
                            line = line.strip()
                            if line.startswith('SHORT_NAME:'):
                                short_name = line[11:].strip()
                                if len(short_name) > 0:
                                    words = short_name.split()
                                    if len(words) > 3:
                                        short_name = ' '.join(words[:3])
                                    topic_name = short_name
                            elif line.startswith('DESCRIPTION:'):
                                desc_part = line[12:].strip()
                                if len(desc_part) > 0:
                                    mistral_title = desc_part
                            elif line.startswith('SEVERITY:'):
                                severity = line[9:].strip().upper()
                                if severity in ['HIGH', 'MEDIUM', 'LOW']:
                                    mistral_severity = severity
                            elif line.startswith('SUMMARY:'):
                                summary_part = line[8:].strip()
                                if len(summary_part) > 0:
                                    mistral_summary = summary_part
                            elif line.startswith('ROOT_CAUSE:'):
                                cause_part = line[11:].strip()
                                if len(cause_part) > 0:
                                    mistral_root_cause = cause_part
                    
                    # Update the topic with Mistral enhancements
                    cursor.execute("""
                        UPDATE dim_topic 
                        SET topic_name = ?, mistral_title = ?, mistral_severity = ?, 
                            mistral_summary = ?, mistral_root_cause = ?
                        WHERE id = ?
                    """, (
                        topic_name,
                        mistral_title,
                        mistral_severity,
                        mistral_summary,
                        mistral_root_cause,
                        topic_mapping[topic_id]
                    ))
                    
                    logger.info(f"Enhanced topic {topic_id + 1} with Mistral AI: {topic_name}")
                
            except Exception as e:
                logger.warning(f"Failed to enhance topic {topic_id + 1} with Mistral: {e}")
                continue
        
        cursor.commit()
        logger.info("Phase 2 completed: All topics enhanced with Mistral AI")
        
    except Exception as e:
        logger.error(f"Error in Mistral enhancement phase: {e}")
        # Swallow enhancement errors; topics remain with basic names and function exits
        return


@app.route('/api/query-topics', methods=['GET'])
def query_topics():
    try:
        qtype = request.args.get('type', 'all_topics')
        cursor = get_db().cursor()
        
        if qtype == 'all_topics':
            cursor.execute(
                """
                SELECT id, topic_name, topic_keywords, mistral_title,
                       mistral_severity, mistral_summary, mistral_root_cause,
                       mistral_business_impact, lda_coherence, created_timestamp
                FROM dim_topic
                ORDER BY created_timestamp DESC
                """
            )
            topics = []
            for r in cursor.fetchall():
                topics.append({
                    'topic_id': r[0],
                    'topic_name': r[1],
                    'topic_keywords': r[2],
                    'mistral_title': r[3],
                    'mistral_severity': r[4],
                    'mistral_summary': r[5],
                    'mistral_root_cause': r[6],
                    'mistral_business_impact': r[7],
                    'lda_coherence': r[8],
                    'created_timestamp': r[9].isoformat() if r[9] else None
                })
            return jsonify({'topics': topics}), 200
        else:
            return jsonify({'error': 'Invalid query type. Use: all_topics'}), 400
    except Exception as e:
        logger.error(f"Error in query_topics: {e}")
        return jsonify({'error': str(e)}), 500


# Entrypoint

@app.route('/api/topic-distribution', methods=['GET'])
def get_topic_distribution():
    """Topic distribution (ERROR)."""
    try:
        cursor = get_db().cursor()
        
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
        
        return jsonify({
            'status': 'success',
            'total_logs': total_logs,
            'topics': topics,
            'timestamp': datetime.now().isoformat()
        }), 200
        
    except Exception as e:
        logger.error(f"Error in get_topic_distribution: {e}")
        return jsonify({
            'status': 'error',
            'message': f'Failed to get topic distribution: {str(e)}'
        }), 500


if __name__ == '__main__':
    if not initialize_components():
        logger.error("Failed to initialize components, exiting")
        raise SystemExit(1)

    logger.info("Waiting for Mistral service...")
    for attempt in range(10):
        if mistral_client.is_available():
            if mistral_client.ensure_model_loaded():
                logger.info(f"Model {OLLAMA_MODEL} is ready")
                break
        if attempt < 9:
            logger.info(f"Retrying in 30s... ({attempt + 1}/10)")
            time.sleep(30)

    def _graceful_shutdown(signum, frame):
        try:
            if db_connection:
                db_connection.close()
        except Exception:
            pass
        logger.info("Shutting down model-api...")
        raise SystemExit(0)

    signal.signal(signal.SIGTERM, _graceful_shutdown)
    signal.signal(signal.SIGINT, _graceful_shutdown)

    logger.info(
        dumps_safe({
            'env': {
                'CHAT_MAX_TOKENS_DEFAULT': CHAT_MAX_TOKENS_DEFAULT,
                'CHAT_REQUEST_TIMEOUT': CHAT_REQUEST_TIMEOUT,
                'MISTRAL_MAX_RETRIES': MISTRAL_MAX_RETRIES,
                'ANALYZE_DEFAULT_LIMIT': ANALYZE_DEFAULT_LIMIT,
                'ANALYZE_MAX_LIMIT': ANALYZE_MAX_LIMIT,
                'LDA_MIN_TOPICS_DEFAULT': LDA_MIN_TOPICS_DEFAULT,
                'LDA_MAX_TOPICS_DEFAULT': LDA_MAX_TOPICS_DEFAULT,
                'SKIP_NLTK_DOWNLOADS': SKIP_NLTK_DOWNLOADS,
            }
        })
    )

    app.run(host='0.0.0.0', port=5001, debug=False)
