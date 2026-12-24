# Running it on a server

The project runs with Docker Compose. There are two files:

| File | When to use it |
| --- | --- |
| `docker-compose.yaml` | To try it on your computer. The passwords are fixed |
| `docker-compose.enhanced.yaml` | On a server. The passwords, ports and folders come from `.env`, and each service has memory limits and health checks |

```bash
cp .env.example .env     # then change the values
docker compose -f docker-compose.enhanced.yaml --profile caching up -d --build
```

The settings are explained in the [setup guide](QUICK_START.md#settings).

## Before you open it to other people

- Change every password in `.env`, and set a `JWT_SECRET` of at least 32 random characters.
- Change the default accounts in `dynamic-db-connector/src/main/resources/users.properties`.
- Set your own mail server in `application.properties`.
- Put a web server with HTTPS in front of the console.
- Only leave the console reachable from outside. Close the ports of RabbitMQ, Redis, SQL Server, Adminer, Ollama and the error analysis.
- Give each database connection an account with only the rights it needs.

## Check that it works

```bash
docker compose -f docker-compose.enhanced.yaml ps
curl -I http://localhost        # the console answers with 200
```

## Update it

```bash
git pull
docker compose -f docker-compose.enhanced.yaml --profile caching up -d --build
```

The warehouse and the LLM are kept in Docker volumes, so an update does not erase them.
