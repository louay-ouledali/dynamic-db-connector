# Setup guide

You need Docker Desktop (or Docker with Compose) and about 10 GB of free space. 8 GB of memory is comfortable.

## Start it

```bash
git clone https://github.com/louay-ouledali/dynamic-db-connector.git
cd dynamic-db-connector
docker compose up -d
docker compose ps        # every service should be "Up"
```

Open http://localhost and sign in. The default accounts are in `dynamic-db-connector/src/main/resources/users.properties`: change them before any real use.

The first error analysis takes longer, because the LLM is downloaded once.

## Connect your first database

1. Open **Connection Configuration** and choose the engine.
2. Fill in the host, the port, the database name, the username and the password. For a database on your own computer, use `host.docker.internal` as the host.
3. Press **Test Connection**, then **Add to Managed**.
4. Open the dashboard and start the monitoring.

## Addresses

| Part | Address |
| --- | --- |
| Web console | http://localhost |
| Backend | http://localhost:8080 (list of its routes at `/swagger-ui.html`) |
| Error analysis | http://localhost:5001 |
| RabbitMQ admin page | http://localhost:15672 |
| Adminer, to look inside the warehouse | http://localhost:8081 |
| SQL Server warehouse | `localhost,11433` |
| Redis | `localhost:6379` |
| Ollama | http://localhost:11434 |

## Settings

`docker-compose.yaml` works as it is, with fixed test passwords. To choose your own passwords, ports and folders, use the second file, which reads them from `.env`:

```bash
cp .env.example .env
docker compose -f docker-compose.enhanced.yaml --profile caching up -d
```

| Setting | What it does |
| --- | --- |
| `JWT_SECRET` | Signs the sessions. Use at least 32 characters |
| `DB_PASSWORD` | Password of the warehouse |
| `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | Login of the message queue |
| `OLLAMA_MODEL` | The LLM to use, any model available on Ollama |
| `CHAT_MAX_TOKENS` | Longest answer of the assistant |
| `PSEUDONYMIZE` | Data hiding, `true` by default |
| `PSEUDO_PROFILE` | What to hide: `it` for server logs (default), `clinical` for patient data |
| `LOG_MOUNT_PATH`, `MYSQL_MOUNT_PATH`, `POSTGRES_MOUNT_PATH` | Folders of your computer where the databases write their logs |
| `FRONTEND_PORT`, `BACKEND_PORT`, `MODEL_API_PORT`, `REDIS_PORT`, `OLLAMA_PORT`, `ADMINER_PORT`, `DB_HOST_PORT` | Ports, if one is already taken |

The email alerts need a mail server: set the `spring.mail` lines in `dynamic-db-connector/src/main/resources/application.properties`.

## Common problems

| What you see | What to do |
| --- | --- |
| A service keeps restarting | `docker compose logs --tail=50 backend` (or the name of the service) |
| A port is already taken | Change it in `.env` and use the second compose file |
| No logs arrive | Check that the log folders exist on your computer, and that the connection has a log file path |
| The assistant is unavailable | Wait for the LLM to finish downloading: `docker compose logs -f model-api` |
