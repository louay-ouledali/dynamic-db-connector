#!/bin/bash
# init_mistral.sh - Initialize Mistral model for the enhanced API
# Usage: Run this script inside a container or where Ollama service is accessible
# Example: docker exec -it mistral-ai /bin/bash -c "curl -X POST http://localhost:11434/api/pull -d '{\"name\":\"mistral:7b\"}'"

echo "🚀 Initializing Mistral 7B model..."

# Wait for Ollama service to be ready (with timeout)
echo "⏳ Waiting for Ollama service..."
TIMEOUT=300  # 5 minutes timeout
ELAPSED=0
until curl -f http://mistral-ai:11434/api/tags &>/dev/null; do
    if [ $ELAPSED -ge $TIMEOUT ]; then
        echo "❌ Timeout waiting for Ollama service after ${TIMEOUT}s"
        exit 1
    fi
    echo "Waiting for Ollama service to be ready... (${ELAPSED}s)"
    sleep 5
    ELAPSED=$((ELAPSED + 5))
done

echo "✅ Ollama service is ready!"

# Check available disk space before pulling (Mistral 7B is ~4GB)
AVAILABLE_SPACE=$(df /tmp | tail -1 | awk '{print $4}')
REQUIRED_SPACE=4194304  # 4GB in KB
if [ $AVAILABLE_SPACE -lt $REQUIRED_SPACE ]; then
    echo "⚠️  Warning: Less than 4GB available space. Mistral 7B requires ~4GB"
fi

# Pull Mistral 7B model if not already present
echo "📥 Checking for Mistral 7B model..."
if ! curl -s http://mistral-ai:11434/api/tags | grep -q "mistral:7b"; then
    echo "🔄 Pulling Mistral 7B model (this may take 10-30 minutes)..."
    echo "💡 You can monitor progress in the mistral-ai container logs"
    
    # Use proper JSON and add progress monitoring
    curl -X POST http://mistral-ai:11434/api/pull \
         -H "Content-Type: application/json" \
         -d '{"name": "mistral:7b", "stream": false}' \
         --max-time 3600 \
         --progress-bar
    
    if [ $? -eq 0 ]; then
        echo "✅ Mistral 7B model pulled successfully!"
        # Verify the model is actually available
        if curl -s http://mistral-ai:11434/api/tags | grep -q "mistral:7b"; then
            echo "🎯 Model verification: Mistral 7B is now available"
        else
            echo "⚠️  Warning: Model pull completed but verification failed"
        fi
    else
        echo "❌ Failed to pull Mistral 7B model"
        echo "💡 Try checking mistral-ai container logs: docker logs mistral-ai"
        exit 1
    fi
else
    echo "✅ Mistral 7B model already available!"
fi

echo "🎉 Mistral initialization complete!"
echo "🔗 You can now use the enhanced model API with Mistral 7B support"
