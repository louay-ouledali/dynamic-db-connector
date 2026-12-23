# Dynamic DB Connector

Short, pragmatic data ops stack with:
- Spring Boot backend (JWT, SQL Server, RabbitMQ, Redis)
- Angular frontend (served by Nginx)
- Python model API (LDA + LLM through Ollama)
- Log consumer (RabbitMQ -> SQL Server)

## Quick start

- Default (simple):
```bash
# Windows PowerShell
# from repo root
docker compose up -d
```

- Enhanced (env-driven, healthchecks, limits):
```bash
# Windows PowerShell
# from repo root
# optional: create .env (see below)
docker compose -f docker-compose.enhanced.yaml --profile caching up -d
```

## Services & ports (defaults)
- frontend: http://localhost:80
- backend API: http://localhost:8080
- model-api: http://localhost:5001
- rabbitmq mgmt: http://localhost:15672 (default user/pass in .env)
- rabbitmq amqp: amqp://localhost:5672
- sqlserver: localhost,11433 (sa / DB password in .env)
- adminer: http://localhost:8081
- redis: localhost:6379 (enhanced compose can require password)
- ollama (LLM): http://localhost:11434

## Env (.env examples)
Create a `.env` at repo root to override sensible defaults.

```
# Security
JWT_SECRET=change-me-32+chars

# Database
DB_NAME=log_analysis_dw
DB_PASSWORD=YourStrong!Password123
DB_HOST_PORT=11433

# RabbitMQ
RABBITMQ_USER=admin
RABBITMQ_PASSWORD=secure_password

# Ports
FRONTEND_PORT=80
BACKEND_PORT=8080
MODEL_API_PORT=5001
REDIS_PORT=6379
OLLAMA_PORT=11434
ADMINER_PORT=8081

# Logs (Windows host paths)
LOG_MOUNT_PATH=C:/app
MYSQL_MOUNT_PATH=C:/xampp
POSTGRES_MOUNT_PATH=C:/temp/postgresql_logs

# Model API
# Enhanced compose: any Ollama model you like. Leave it commented out to use the default.
# OLLAMA_MODEL=name:size
CHAT_MAX_TOKENS=250
```

## Common flows
- Login to UI, manage DB connections, run read-only SQL preview, generate DDL, transfer data.
- Error management: view aggregated logs; model-api can analyze ERROR logs with LDA; chat with the LLM.

## Build notes
- backend: `dynamic-db-connector/Dockerfile` (Maven build, Java 21, Spring Boot jar)
- frontend: `frontend/Dockerfile` (Angular build -> Nginx serve)
- model-api: `python-scripts/model_api/Dockerfile`
- log-consumer: `python-scripts/log_consumer/Dockerfile`

## Healthchecks (enhanced compose)
- backend: `/actuator/health`
- rabbitmq/redis/sqlserver/ollama: simple ping endpoints

## Troubleshooting
- The first LLM request downloads the model; initial call may be slow.
- On Windows, ensure mounted log paths exist (see .env paths above).
- If ports are taken, override in `.env`.

