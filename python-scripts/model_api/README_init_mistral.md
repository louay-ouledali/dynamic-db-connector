# Mistral Model Initialization Script

## Purpose
The `init_mistral.sh` script automates the initialization of the Mistral 7B model for use with the enhanced model API. It ensures the Ollama service is ready and downloads the required AI model.

## Usage

### Option 1: Run from Host (Linux/Mac/WSL)
```bash
cd python-scripts/model_api
chmod +x init_mistral.sh
./init_mistral.sh
```

### Option 2: Run inside Docker Container
```bash
# Copy script to mistral-ai container and execute
docker cp python-scripts/model_api/init_mistral.sh mistral-ai:/tmp/
docker exec mistral-ai chmod +x /tmp/init_mistral.sh
docker exec mistral-ai /tmp/init_mistral.sh
```

### Option 3: Manual Model Pull (Alternative)
```bash
# Direct API call to pull Mistral 7B
curl -X POST http://localhost:11434/api/pull \
     -H "Content-Type: application/json" \
     -d '{"name": "mistral:7b"}'
```

## What the Script Does

1. **Service Check**: Waits for Ollama service to be ready (5-minute timeout)
2. **Space Check**: Verifies sufficient disk space (~4GB required)
3. **Model Check**: Checks if Mistral 7B is already available
4. **Model Download**: Downloads Mistral 7B if not present (10-30 minutes)
5. **Verification**: Confirms model is accessible after download

## Prerequisites

- Ollama service running (mistral-ai container)
- At least 4GB available disk space
- Network connectivity for model download
- curl command available

## Troubleshooting

### Script Hangs on Service Check
- Check if mistral-ai container is running: `docker ps`
- Check container logs: `docker logs mistral-ai`
- Verify port 11434 is accessible

### Model Download Fails
- Check internet connectivity
- Verify sufficient disk space
- Check Ollama service logs for errors
- Try manual model pull with curl

### Model Not Available After Download
- Wait a few minutes for model to be fully loaded
- Restart mistral-ai container: `docker restart mistral-ai`
- Check available models: `curl http://localhost:11434/api/tags`

## Environment Variables

The script uses these default values:
- `OLLAMA_HOST`: mistral-ai (Docker service name)
- `OLLAMA_PORT`: 11434
- `MODEL_NAME`: mistral:7b
- `TIMEOUT`: 300 seconds (5 minutes)

## Notes

- The script is idempotent - safe to run multiple times
- Model download is a one-time operation per deployment
- Mistral 7B model is approximately 4GB in size
- Download time varies based on internet speed (typically 10-30 minutes)
