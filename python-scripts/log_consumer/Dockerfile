FROM python:3.11-slim

# Avoid interactive prompts during build
ENV DEBIAN_FRONTEND=noninteractive

# Install base build tools and unixODBC
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        gcc \
        g++ \
        gnupg2 \
        unixodbc && \
    rm -rf /var/lib/apt/lists/*

# --- FIXED Microsoft ODBC Driver 17 install (using modern gpg approach) ---
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        curl \
        apt-transport-https \
        ca-certificates \
        gnupg \
        lsb-release && \
    \
    # Purge old ODBC packages before adding Microsoft repo
    dpkg --remove --force-remove-reinstreq libodbc1 odbcinst odbcinst1debian2 || true && \
    apt-get purge -y \
        unixodbc \
        unixodbc-dev \
        libodbc1 \
        odbcinst \
        odbcinst1debian2 || true && \
    apt-get autoremove -y && \
    \
    # Ensure dpkg is in a clean state
    dpkg --configure -a || true && \
    apt-get install -f -y && \
    \
    # Add Microsoft repo using modern approach (no apt-key)
    curl -sSL https://packages.microsoft.com/keys/microsoft.asc | \
        gpg --dearmor | \
        tee /etc/apt/trusted.gpg.d/microsoft.gpg > /dev/null && \
    curl -sSL https://packages.microsoft.com/config/debian/11/prod.list \
        > /etc/apt/sources.list.d/mssql-release.list && \
    \
    apt-get update && \
    ACCEPT_EULA=Y apt-get install -y --no-install-recommends \
        msodbcsql17 \
        unixodbc && \
    rm -rf /var/lib/apt/lists/*

# Copy application code
WORKDIR /app
COPY . /app

# Install Python dependencies with timeout, retry configurations, and fallback strategy
RUN pip install --upgrade pip && \
    (pip install --no-cache-dir \
        --timeout 300 \
        --retries 3 \
        --default-timeout=300 \
        --trusted-host pypi.org \
        --trusted-host pypi.python.org \
        --trusted-host files.pythonhosted.org \
        -r requirements.txt || \
    # Fallback: install packages individually if batch install fails
    (pip install --no-cache-dir --timeout 300 --retries 3 pyodbc==5.0.1 && \
     pip install --no-cache-dir --timeout 300 --retries 3 pandas==2.1.4 && \
     pip install --no-cache-dir --timeout 300 --retries 3 pika==1.3.2))

# Ensure Python outputs are unbuffered for immediate logging in Docker
ENV PYTHONUNBUFFERED=1

# Start application with unbuffered mode for extra safety
CMD ["python", "-u", "log_consumer.py"]
