#!/usr/bin/env python3
"""Redis cache for AI results."""

import redis
import json
import hashlib
from functools import wraps
from typing import Optional, Any
import logging

logger = logging.getLogger(__name__)

class RedisCacheManager:
    """Cache manager."""
    
    def __init__(self, host='redis', port=6379, password=None, db=0):
        self.redis_client = redis.Redis(
            host=host, 
            port=port, 
            password=password,
            db=db,
            decode_responses=True
        )
        
    def generate_cache_key(self, prefix: str, **kwargs) -> str:
        """Stable cache key from params."""
        # Sort parameters for consistent hashing
        sorted_params = sorted(kwargs.items())
        param_string = json.dumps(sorted_params, sort_keys=True)
        param_hash = hashlib.md5(param_string.encode()).hexdigest()
        return f"{prefix}:{param_hash}"
    
    def get(self, key: str) -> Optional[Any]:
        """Get value."""
        try:
            cached_value = self.redis_client.get(key)
            if cached_value:
                return json.loads(cached_value)
        except Exception as e:
            logger.warning(f"Cache get error: {e}")
        return None
    
    def set(self, key: str, value: Any, ttl: int = 300) -> bool:
        """Set value (TTL)."""
        try:
            serialized_value = json.dumps(value, ensure_ascii=False, default=str)
            return self.redis_client.setex(key, ttl, serialized_value)
        except Exception as e:
            logger.warning(f"Cache set error: {e}")
            return False
    
    def delete(self, pattern: str = None, key: str = None):
        """Delete keys."""
        try:
            if pattern:
                keys = self.redis_client.keys(pattern)
                if keys:
                    self.redis_client.delete(*keys)
            elif key:
                self.redis_client.delete(key)
        except Exception as e:
            logger.warning(f"Cache delete error: {e}")

# Initialize Redis cache manager
cache_manager = RedisCacheManager()

def cache_ai_result(cache_prefix: str, ttl: int = 300):
    """Decorator cache."""
    def decorator(func):
        @wraps(func)
        def wrapper(*args, **kwargs):
            # Key from args
            cache_key = cache_manager.generate_cache_key(
                cache_prefix, 
                args=args, 
                kwargs=kwargs
            )
            
            # Try cache first
            cached_result = cache_manager.get(cache_key)
            if cached_result is not None:
                logger.info(f"Cache HIT for {cache_prefix}")
                return cached_result
            
            # Compute
            logger.info(f"Cache MISS for {cache_prefix} - executing function")
            result = func(*args, **kwargs)
            
            # Save
            cache_manager.set(cache_key, result, ttl)
            
            return result
        return wrapper
    return decorator

@cache_ai_result("lda_analysis", ttl=600)
def get_lda_analysis(messages, num_topics=5, **kwargs):
    """LDA with cache."""
    logger.info("Performing expensive LDA analysis...")
    return perform_lda_analysis(messages, num_topics, **kwargs)

@cache_ai_result("mistral_analysis", ttl=1800)
def get_mistral_analysis(prompt, max_tokens=250, **kwargs):
    """Mistral with cache."""
    logger.info("Performing expensive Mistral analysis...")
    return mistral_client.generate(prompt, max_tokens)

@cache_ai_result("log_classification", ttl=3600)
def classify_log_message(message, **kwargs):
    """Classification with cache."""
    logger.info("Performing log classification...")
    return perform_classification(message, **kwargs)

@cache_ai_result("trend_analysis", ttl=900)
def get_trend_analysis(server_id, time_range, **kwargs):
    """Trends with cache."""
    logger.info("Performing trend analysis...")
    return perform_trend_analysis(server_id, time_range, **kwargs)

# Cache management endpoints
@app.route('/api/cache/stats', methods=['GET'])
def get_cache_stats():
    """Cache stats."""
    try:
        info = cache_manager.redis_client.info()
        return {
            'connected_clients': info.get('connected_clients', 0),
            'used_memory': info.get('used_memory_human', '0B'),
            'total_commands_processed': info.get('total_commands_processed', 0),
            'keyspace_hits': info.get('keyspace_hits', 0),
            'keyspace_misses': info.get('keyspace_misses', 0),
            'hit_rate': info.get('keyspace_hits', 0) / max(
                info.get('keyspace_hits', 0) + info.get('keyspace_misses', 0), 1
            ) * 100
        }
    except Exception as e:
        return {'error': str(e)}, 500

@app.route('/api/cache/clear', methods=['POST'])
def clear_cache():
    """Clear cache."""
    data = request.get_json() or {}
    pattern = data.get('pattern', '*')
    
    try:
        cache_manager.delete(pattern=pattern)
        return {'message': f'Cache cleared for pattern: {pattern}'}
    except Exception as e:
        return {'error': str(e)}, 500

def perform_lda_analysis(messages, num_topics, **kwargs):
    pass

def perform_classification(message, **kwargs):
    pass

def perform_trend_analysis(server_id, time_range, **kwargs):
    pass
