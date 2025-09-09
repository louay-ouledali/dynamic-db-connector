#!/bin/bash
# Init Mistral 7B

echo "Initializing Mistral 7B..."

# Wait for Ollama
echo "Waiting for Ollama..."
TIMEOUT=300  # 5 minutes timeout
ELAPSED=0
until curl -f http://mistral-ai:11434/api/tags &>/dev/null; do
    if [ $ELAPSED -ge $TIMEOUT ]; then
        echo "❌ Timeout waiting for Ollama service after ${TIMEOUT}s"
        exit 1
    fi
    echo "Waiting... (${ELAPSED}s)"
    sleep 5
    ELAPSED=$((ELAPSED + 5))
done

echo "Ollama ready"

# Check space (~4GB needed)
AVAILABLE_SPACE=$(df /tmp | tail -1 | awk '{print $4}')
REQUIRED_SPACE=4194304  # 4GB in KB
if [ $AVAILABLE_SPACE -lt $REQUIRED_SPACE ]; then
    echo "Warning: <4GB free"
fi

# Pull if missing
echo "Checking for Mistral 7B..."
if ! curl -s http://mistral-ai:11434/api/tags | grep -q "mistral:7b"; then
    echo "Pulling Mistral 7B..."
    echo "Check mistral-ai logs for progress"
    
    # Use proper JSON and add progress monitoring
    curl -X POST http://mistral-ai:11434/api/pull \
         -H "Content-Type: application/json" \
         -d '{"name": "mistral:7b", "stream": false}' \
         --max-time 3600 \
         --progress-bar
    
    if [ $? -eq 0 ]; then
    echo "Pull complete"
    # Verify
        if curl -s http://mistral-ai:11434/api/tags | grep -q "mistral:7b"; then
            echo "Verified: model available"
        else
            echo "Warning: pull done but verify failed"
        fi
    else
        echo "Failed to pull"
        echo "Check container logs: docker logs mistral-ai"
        exit 1
    fi
else
    echo "Model already available"
fi

echo "Init complete"
echo "Ready for enhanced model API"
