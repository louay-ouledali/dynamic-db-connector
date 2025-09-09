FROM python:3.11-slim

# noninteractive
ENV DEBIAN_FRONTEND=noninteractive

# base tools + unixODBC
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        gcc \
        g++ \
        gnupg2 \
        unixodbc && \
    rm -rf /var/lib/apt/lists/*

# ODBC17 (modern gpg)
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        curl \
        apt-transport-https \
        ca-certificates \
        gnupg \
        lsb-release && \
    \
    # clean old odbc
    dpkg --remove --force-remove-reinstreq libodbc1 odbcinst odbcinst1debian2 || true && \
    apt-get purge -y \
        unixodbc \
        unixodbc-dev \
        libodbc1 \
        odbcinst \
        odbcinst1debian2 || true && \
    apt-get autoremove -y && \
    \
    # dpkg clean state
    dpkg --configure -a || true && \
    apt-get install -f -y && \
    \
    # add ms repo (no apt-key)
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

# app code
WORKDIR /app
COPY . /app

# pip deps (timeouts)
RUN pip install --upgrade pip && \
    pip install --no-cache-dir \
        --timeout 600 \
        --retries 5 \
        --default-timeout=600 \
        --trusted-host pypi.org \
        --trusted-host pypi.python.org \
        --trusted-host files.pythonhosted.org \
        -r requirements.txt

# NLTK data
RUN python -c "import ssl; ssl._create_default_https_context = ssl._create_unverified_context" && \
    python -m nltk.downloader stopwords punkt wordnet averaged_perceptron_tagger

# extras
RUN apt-get update && apt-get install -y curl && rm -rf /var/lib/apt/lists/*

# run
CMD ["python", "enhanced_model_api_fixed.py"]
