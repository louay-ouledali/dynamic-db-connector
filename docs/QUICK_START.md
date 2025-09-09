# 🚀 Quick Start Guide

> Get your Dynamic Database Connector up and running in minutes!

## 🎯 Prerequisites Checklist

Before starting, ensure you have:

- ✅ **Docker Desktop** (latest version)
- ✅ **Docker Compose** (v2.0+)
- ✅ **Git** (for cloning the repository)
- ✅ **8GB+ RAM** (recommended for optimal performance)
- ✅ **10GB+ free disk space** (for Docker images)

## ⚡ 5-Minute Setup

### 1️⃣ **Clone & Navigate**

```bash
# Clone the repository
git clone <your-repository-url>
cd dynamic_stage

# Verify the structure
ls -la
```

### 2️⃣ **One-Command Launch**

```bash
# 🚀 Start the entire platform
docker-compose up -d

# 📊 Check all services are running
docker-compose ps
```

Expected output:
```
NAME                    IMAGE                           STATUS
backend-app             dynamic-db-connector:latest    Up
frontend-app            frontend:latest                 Up
rabbitmq                rabbitmq:3-management-alpine   Up
sqlserver               mcr.microsoft.com/mssql/...    Up
model-api               model-api:latest                Up
log-consumer            log-consumer:latest             Up
ollama                  ollama/ollama:latest            Up
```

### 3️⃣ **Access Your Applications**

| 🌐 Service | 🔗 URL | 👤 Credentials |
|------------|--------|----------------|
| **Main Application** | http://localhost:4200 | admin/admin123 |
| **API Documentation** | http://localhost:8080/swagger-ui.html | - |
| **RabbitMQ Management** | http://localhost:15672 | guest/guest |
| **AI API Health** | http://localhost:5001/health | - |

## 🔧 Detailed Setup Steps

### 🛠️ **Step 1: Environment Preparation**

```bash
# Create necessary directories
mkdir -p logs data/rabbitmq data/sqlserver

# Set proper permissions (Linux/Mac)
chmod 755 logs data

# Windows PowerShell
New-Item -ItemType Directory -Force -Path logs, data\rabbitmq, data\sqlserver
```

### 🛠️ **Step 2: Configuration Verification**

Check that your `docker-compose.yaml` has the correct settings:

```yaml
# Verify these services are present
services:
  - rabbitmq        # Message broker
  - sqlserver       # Database
  - backend         # Spring Boot API
  - frontend        # Angular UI
  - model-api       # AI Analysis
  - log-consumer    # Log processing
  - ollama         # Mistral 7B LLM
```

### 🛠️ **Step 3: First-Time Setup**

```bash
# Download and start all services
docker-compose up -d

# Wait for services to initialize (this may take 2-3 minutes)
echo "⏳ Waiting for services to start..."
sleep 30

# Verify all services are healthy
docker-compose logs --tail=10
```

## 🔍 Verification Steps

### ✅ **Health Check Commands**

```bash
# Check all containers
docker-compose ps

# Backend API health
curl http://localhost:8080/actuator/health

# Frontend accessibility
curl -I http://localhost:4200

# RabbitMQ management
curl -u guest:guest http://localhost:15672/api/overview

# AI Engine health
curl http://localhost:5001/health
```

### ✅ **Expected Responses**

```json
// Backend health response
{
  "status": "UP",
  "components": {
    "db": {"status": "UP"},
    "rabbit": {"status": "UP"},
    "diskSpace": {"status": "UP"}
  }
}

// AI Engine health response
{
  "status": "healthy",
  "mistral_model": "available",
  "lda_engine": "ready",
  "database_connection": "connected"
}
```

## 🎮 First Steps Tutorial

### 🔐 **Step 1: Login to the Application**

1. Open http://localhost:4200 in your browser
2. Use default credentials:
   - **Username**: `admin`
   - **Password**: `admin123`
3. You should see the main dashboard

### 🗃️ **Step 2: Configure Your First Database Connection**

1. Navigate to **"Database Configuration"** tab
2. Click **"Add New Connection"**
3. Fill in the test connection details:

```json
{
  "identifier": "test-mysql",
  "connectorType": "mysql",
  "host": "host.docker.internal",
  "port": 3306,
  "username": "root",
  "password": "your-password",
  "databaseName": "testdb"
}
```

4. Click **"Test Connection"** to verify
5. Click **"Save Configuration"**

### 📊 **Step 3: View Real-time Analytics**

1. Go to **"Analytics & Insights"** tab
2. Upload sample log data or wait for auto-generated logs
3. Watch the AI-powered analysis in action:
   - 📊 Topic modeling results
   - 🤖 Mistral 7B insights
   - 🚨 Anomaly detection alerts

### 🔍 **Step 4: Monitor System Health**

1. Check **"System Monitoring"** dashboard
2. View real-time metrics:
   - 🔄 Connection pool status
   - 📈 Message queue metrics
   - 🧠 AI processing performance
   - 💾 Database health indicators

## 🚨 Troubleshooting

### ❌ **Common Issues & Solutions**

#### 🐳 **Docker Issues**

```bash
# Issue: Services not starting
docker-compose down
docker system prune -a  # Warning: removes all unused containers
docker-compose up -d

# Issue: Port conflicts
# Check for conflicting services
netstat -tulpn | grep :8080
# Kill conflicting processes or change ports in docker-compose.yaml
```

#### 🗃️ **Database Connection Issues**

```bash
# Check SQL Server logs
docker-compose logs sqlserver

# Reset SQL Server container
docker-compose stop sqlserver
docker-compose rm sqlserver
docker-compose up -d sqlserver
```

#### 🤖 **AI Engine Issues**

```bash
# Check Mistral model download
docker-compose logs ollama

# Manually pull Mistral model
docker-compose exec ollama ollama pull mistral:7b

# Restart AI services
docker-compose restart model-api ollama
```

#### 🌐 **Frontend Issues**

```bash
# Clear browser cache and cookies
# Or try incognito/private mode

# Check frontend logs
docker-compose logs frontend

# Rebuild frontend if needed
docker-compose build frontend
docker-compose up -d frontend
```

### 🔧 **Debug Mode**

Enable debug logging for detailed troubleshooting:

```bash
# Enable debug mode
export LOGGING_LEVEL_ROOT=DEBUG
docker-compose up -d

# View detailed logs
docker-compose logs -f backend
```

## 📱 Mobile Access

The application is responsive and works on mobile devices:

- 📱 **Phone**: Optimized layout for small screens
- 📟 **Tablet**: Enhanced touch interactions
- 💻 **Desktop**: Full feature set available

## 🎯 Next Steps

Once your system is running:

1. 📖 **Read the [Architecture Guide](ARCHITECTURE.md)** to understand the system
2. 🔧 **Explore [Configuration Options](CONFIG.md)** for customization
3. 👥 **Set up additional users** with different roles
4. 📊 **Connect your real databases** for live monitoring
5. 🤖 **Customize AI models** for your specific use cases
6. 🚀 **Plan your production deployment**

## 🆘 Getting Help

If you encounter issues:

1. 📖 Check this guide and the main [README](../README.md)
2. 🔍 Search existing [GitHub issues](link-to-issues)
3. 🐛 Create a new issue with:
   - Steps to reproduce
   - Error messages
   - Docker logs output
   - System information

## 🎉 Success!

You now have a fully functional Dynamic Database Connector with AI-powered analytics running locally! 

🎊 **Congratulations!** You're ready to explore the power of intelligent database management and log analysis.

---

<div align="center">

**🚀 Ready to dive deeper?**

[![📖 Read Architecture Guide](https://img.shields.io/badge/📖-Architecture%20Guide-blue?style=for-the-badge)](ARCHITECTURE.md)
[![🔧 Configuration Options](https://img.shields.io/badge/🔧-Configuration-green?style=for-the-badge)](CONFIG.md)
[![🚀 Deployment Guide](https://img.shields.io/badge/🚀-Deployment-orange?style=for-the-badge)](DEPLOYMENT.md)

</div>
