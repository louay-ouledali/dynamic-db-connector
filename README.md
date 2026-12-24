<p align="center">
  <img src="docs/logo.svg" alt="Dynamic Database Connector logo" width="140">
</p>

<h1 align="center">Dynamic Database Connector</h1>

<p align="center">
  <b>One web console for MySQL, PostgreSQL, SQL Server and Oracle.</b><br/>
  Connect your databases, watch them, query them and move data between them,<br/>
  then let a local LLM explain the errors in their logs.
</p>

<p align="center">
  <a href="https://louay-ouledali.web.app/projects/dynamic-db-connector"><img src=".github/live-presentation.svg" alt="Watch the live presentation" width="380"></a>
</p>

---

## Overview

Companies often run several database engines at once. Each one has its own tools, its own data types and its own log files, so checking a server, copying a table or finding out why something failed means switching from one program to another.

Dynamic Database Connector brings the four engines together in one web page. It checks that they are up, runs queries, copies tables from one engine to another, and collects their logs in one place. The errors are then grouped by topic and explained in plain words by an LLM that runs on your own machine.

I built it during my summer internship at MS Solutions Tunisia, July to August 2025.

## Features

- **Four engines, one console**: MySQL, PostgreSQL, SQL Server and Oracle, connected directly or through an SSH tunnel.
- **Monitoring**: checks every connection at the interval you choose, 10 seconds by default. When one drops, it tries to restart the connection pool and emails a report.
- **SQL explorer**: read-only queries, with results by page and export to CSV or JSON.
- **Data transfer**: pick the source query, match the columns, and the target table is created with the right types for its engine. The copy runs in the background and can be cancelled.
- **Log collection**: new log lines go through RabbitMQ to a Python service that sorts them and stores them in a SQL Server data warehouse.
- **Error analysis**: topic modeling (LDA) groups similar errors, then the LLM names each group and explains it. A chat assistant answers questions about them.
- **Data hiding**: email addresses, network addresses, server names, phone numbers and dates are replaced by placeholders before a prompt reaches the LLM, and put back in its answer.
- **Dashboards**: Power BI reports inside the console.
- **Accounts and roles**: users can check and query, administrators also manage accounts, transfers and errors.

## Tech stack

| Component | Technology |
|-----------|------------|
| Web console | Angular 20, TypeScript, Angular Material, Chart.js |
| Backend | Java 21, Spring Boot, Spring Security (JWT) |
| Messages and cache | RabbitMQ, Redis |
| Error analysis | Python, Flask, Gensim (LDA), Ollama |
| Data warehouse | SQL Server, star schema |
| Dashboards | Power BI |
| Deployment | Docker Compose |

## Getting started

You need Docker, 8 GB of memory and about 10 GB of free space.

```bash
git clone https://github.com/louay-ouledali/dynamic-db-connector.git
cd dynamic-db-connector
docker compose up -d
```

The [setup guide](docs/QUICK_START.md) has the first steps, the addresses, the settings and the common fixes.

## Project structure

```
frontend/                      Angular web console
dynamic-db-connector/          Spring Boot backend
python-scripts/log_consumer/   reads the logs from RabbitMQ and fills the warehouse
python-scripts/model_api/      error analysis, chat assistant and data hiding
docs/                          guides
```

## Guides

- [Setup guide](docs/QUICK_START.md)
- [How it is built](docs/ARCHITECTURE.md)
- [The screens](docs/UI_GUIDE.md)
- [Running it on a server](docs/DEPLOYMENT.md)
- [How the errors are grouped (LDA)](docs/LDA_EXPLAINED.md)

---

<p align="center"><sub>© 2025 Louay Ouled Ali</sub></p>
