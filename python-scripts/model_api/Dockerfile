FROM python:3.11-slim

# Avoid interactive prompts during build
ENV DEBIAN_FRONTEND=noninteractive

# Base build tools and unixODBC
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

# Install Python dependencies with enhanced timeout and retry settings
RUN pip install --upgrade pip && \
    pip install --no-cache-dir \
        --timeout 600 \
        --retries 5 \
        --default-timeout=600 \
        --trusted-host pypi.org \
        --trusted-host pypi.python.org \
        --trusted-host files.pythonhosted.org \
        -r requirements.txt

# Download NLTK data with timeout handling
RUN python -c "import ssl; ssl._create_default_https_context = ssl._create_unverified_context" && \
    python -m nltk.downloader stopwords punkt wordnet averaged_perceptron_tagger

# Install additional tools for debugging
RUN apt-get update && apt-get install -y curl && rm -rf /var/lib/apt/lists/*

# Start enhanced application
CMD ["python", "enhanced_model_api_fixed.py"]
