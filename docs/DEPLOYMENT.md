# 🚀 Deployment Guide

> Complete guide for deploying the Dynamic Database Connector to production environments

## 🎯 Deployment Overview

The Dynamic Database Connector supports multiple deployment strategies, from simple Docker Compose to enterprise Kubernetes clusters.

## 🐳 Docker Deployment

### 🔧 **Production Docker Compose**

Use the optimized production configuration:

```bash
# Deploy to production
docker-compose -f docker-compose.production.yaml up -d

# Verify deployment
docker-compose ps
docker-compose logs --tail=50
```

#### 📋 **Production Configuration**

```yaml
# docker-compose.production.yaml
version: '3.8'

services:
  # Load Balancer
  nginx:
    image: nginx:alpine
    ports:
      - "80:80"
      - "443:443"
    volumes:
      - ./nginx/nginx.conf:/etc/nginx/nginx.conf
      - ./ssl:/etc/nginx/ssl
    depends_on:
      - frontend

  # Frontend - Production Build
  frontend:
    build:
      context: ./frontend
      dockerfile: Dockerfile.prod
    environment:
      - NODE_ENV=production
    deploy:
      replicas: 2
      resources:
        limits:
          memory: 512M
          cpus: '0.5'

  # Backend - Production Configuration
  backend:
    build:
      context: ./dynamic-db-connector
      dockerfile: Dockerfile
    environment:
      - SPRING_PROFILES_ACTIVE=production
      - SPRING_DATASOURCE_PASSWORD=${DB_PASSWORD}
      - JWT_SECRET=${JWT_SECRET}
    deploy:
      replicas: 3
      resources:
        limits:
          memory: 1G
          cpus: '1.0'
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:8080/actuator/health"]
      interval: 30s
      timeout: 10s
      retries: 3

  # Database - Production SQL Server
  sqlserver:
    image: mcr.microsoft.com/mssql/server:2019-latest
    environment:
      - ACCEPT_EULA=Y
      - SA_PASSWORD=${SQL_PASSWORD}
      - MSSQL_ENCRYPT=false
    volumes:
      - sqlserver_data_prod:/var/opt/mssql
      - ./backups:/var/opt/mssql/backup
    deploy:
      resources:
        limits:
          memory: 4G
          cpus: '2.0'

  # Message Queue - Production RabbitMQ
  rabbitmq:
    image: rabbitmq:3-management-alpine
    environment:
      - RABBITMQ_DEFAULT_USER=${RABBITMQ_USER}
      - RABBITMQ_DEFAULT_PASS=${RABBITMQ_PASS}
    volumes:
      - rabbitmq_data_prod:/var/lib/rabbitmq
    deploy:
      resources:
        limits:
          memory: 1G
          cpus: '0.5'

volumes:
  sqlserver_data_prod:
  rabbitmq_data_prod:
```

### 🔐 **Environment Variables**

Create a `.env.production` file:

```bash
# Database Configuration
DB_PASSWORD=YourStrongProductionPassword123!
SQL_PASSWORD=YourStrongProductionPassword123!

# Authentication
JWT_SECRET=YourVeryLongAndRandomJWTSecretKeyForProduction

# RabbitMQ
RABBITMQ_USER=produser
RABBITMQ_PASS=YourRabbitMQPassword123!

# AI Configuration
MISTRAL_MODEL=mistral:7b
AI_PROCESSING_THREADS=4

# Monitoring
LOGGING_LEVEL=INFO
METRICS_ENABLED=true
```

## ☸️ Kubernetes Deployment

### 🛠️ **Kubernetes Manifests**

#### 📦 **Namespace**

```yaml
# k8s/namespace.yaml
apiVersion: v1
kind: Namespace
metadata:
  name: dynamic-db-connector
  labels:
    name: dynamic-db-connector
```

#### 🗃️ **ConfigMap**

```yaml
# k8s/configmap.yaml
apiVersion: v1
kind: ConfigMap
metadata:
  name: app-config
  namespace: dynamic-db-connector
data:
  spring.profiles.active: "production"
  logging.level.root: "INFO"
  app.jwt.expirationMs: "86400000"
  app.rabbitmq.exchange-name: "log_exchange"
  app.rabbitmq.queue-name: "log_queue"
```

#### 🔐 **Secrets**

```yaml
# k8s/secrets.yaml
apiVersion: v1
kind: Secret
metadata:
  name: app-secrets
  namespace: dynamic-db-connector
type: Opaque
data:
  db-password: <base64-encoded-password>
  jwt-secret: <base64-encoded-jwt-secret>
  rabbitmq-user: <base64-encoded-user>
  rabbitmq-pass: <base64-encoded-password>
```

#### 🛡️ **Backend Deployment**

```yaml
# k8s/backend-deployment.yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: backend
  namespace: dynamic-db-connector
spec:
  replicas: 3
  selector:
    matchLabels:
      app: backend
  template:
    metadata:
      labels:
        app: backend
    spec:
      containers:
      - name: backend
        image: dynamic-db-connector:latest
        ports:
        - containerPort: 8080
        env:
        - name: SPRING_PROFILES_ACTIVE
          valueFrom:
            configMapKeyRef:
              name: app-config
              key: spring.profiles.active
        - name: SPRING_DATASOURCE_PASSWORD
          valueFrom:
            secretKeyRef:
              name: app-secrets
              key: db-password
        - name: JWT_SECRET
          valueFrom:
            secretKeyRef:
              name: app-secrets
              key: jwt-secret
        resources:
          requests:
            memory: "512Mi"
            cpu: "250m"
          limits:
            memory: "1Gi"
            cpu: "500m"
        livenessProbe:
          httpGet:
            path: /actuator/health
            port: 8080
          initialDelaySeconds: 30
          periodSeconds: 30
        readinessProbe:
          httpGet:
            path: /actuator/ready
            port: 8080
          initialDelaySeconds: 10
          periodSeconds: 5
---
apiVersion: v1
kind: Service
metadata:
  name: backend-service
  namespace: dynamic-db-connector
spec:
  selector:
    app: backend
  ports:
  - port: 8080
    targetPort: 8080
  type: ClusterIP
```

#### 🌐 **Frontend Deployment**

```yaml
# k8s/frontend-deployment.yaml
apiVersion: apps/v1
kind: Deployment
metadata:
  name: frontend
  namespace: dynamic-db-connector
spec:
  replicas: 2
  selector:
    matchLabels:
      app: frontend
  template:
    metadata:
      labels:
        app: frontend
    spec:
      containers:
      - name: frontend
        image: frontend:latest
        ports:
        - containerPort: 80
        resources:
          requests:
            memory: "256Mi"
            cpu: "100m"
          limits:
            memory: "512Mi"
            cpu: "250m"
---
apiVersion: v1
kind: Service
metadata:
  name: frontend-service
  namespace: dynamic-db-connector
spec:
  selector:
    app: frontend
  ports:
  - port: 80
    targetPort: 80
  type: ClusterIP
```

#### 🌐 **Ingress**

```yaml
# k8s/ingress.yaml
apiVersion: networking.k8s.io/v1
kind: Ingress
metadata:
  name: app-ingress
  namespace: dynamic-db-connector
  annotations:
    kubernetes.io/ingress.class: nginx
    cert-manager.io/cluster-issuer: letsencrypt-prod
    nginx.ingress.kubernetes.io/ssl-redirect: "true"
spec:
  tls:
  - hosts:
    - yourdomain.com
    secretName: app-tls
  rules:
  - host: yourdomain.com
    http:
      paths:
      - path: /api
        pathType: Prefix
        backend:
          service:
            name: backend-service
            port:
              number: 8080
      - path: /
        pathType: Prefix
        backend:
          service:
            name: frontend-service
            port:
              number: 80
```

### 🚀 **Deploy to Kubernetes**

```bash
# Create namespace
kubectl apply -f k8s/namespace.yaml

# Apply secrets (create them first)
kubectl create secret generic app-secrets \
  --from-literal=db-password=YourPassword123! \
  --from-literal=jwt-secret=YourJWTSecret \
  --from-literal=rabbitmq-user=admin \
  --from-literal=rabbitmq-pass=admin123 \
  -n dynamic-db-connector

# Apply configurations
kubectl apply -f k8s/configmap.yaml
kubectl apply -f k8s/

# Verify deployment
kubectl get pods -n dynamic-db-connector
kubectl get services -n dynamic-db-connector
kubectl get ingress -n dynamic-db-connector
```

## ☁️ Cloud Platform Deployments

### 🟦 **Azure Container Instances**

```bash
# Create resource group
az group create --name dynamic-db-rg --location eastus

# Deploy container group
az container create \
  --resource-group dynamic-db-rg \
  --name dynamic-db-connector \
  --image dynamic-db-connector:latest \
  --cpu 2 \
  --memory 4 \
  --ports 8080 \
  --environment-variables \
    SPRING_PROFILES_ACTIVE=production \
  --secure-environment-variables \
    SPRING_DATASOURCE_PASSWORD=YourPassword123!
```

### 🟧 **AWS ECS**

```json
{
  "family": "dynamic-db-connector",
  "networkMode": "awsvpc",
  "requiresCompatibilities": ["FARGATE"],
  "cpu": "1024",
  "memory": "2048",
  "executionRoleArn": "arn:aws:iam::account:role/ecsTaskExecutionRole",
  "containerDefinitions": [
    {
      "name": "backend",
      "image": "your-account.dkr.ecr.region.amazonaws.com/dynamic-db-connector:latest",
      "portMappings": [
        {
          "containerPort": 8080,
          "protocol": "tcp"
        }
      ],
      "environment": [
        {
          "name": "SPRING_PROFILES_ACTIVE",
          "value": "production"
        }
      ],
      "secrets": [
        {
          "name": "SPRING_DATASOURCE_PASSWORD",
          "valueFrom": "arn:aws:secretsmanager:region:account:secret:db-password"
        }
      ],
      "logConfiguration": {
        "logDriver": "awslogs",
        "options": {
          "awslogs-group": "/ecs/dynamic-db-connector",
          "awslogs-region": "us-east-1",
          "awslogs-stream-prefix": "ecs"
        }
      }
    }
  ]
}
```

## 🔧 Infrastructure as Code

### 🏗️ **Terraform Configuration**

```hcl
# terraform/main.tf
provider "aws" {
  region = var.aws_region
}

# VPC Configuration
resource "aws_vpc" "main" {
  cidr_block           = "10.0.0.0/16"
  enable_dns_hostnames = true
  enable_dns_support   = true

  tags = {
    Name = "dynamic-db-vpc"
  }
}

# ECS Cluster
resource "aws_ecs_cluster" "main" {
  name = "dynamic-db-cluster"

  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

# RDS Instance
resource "aws_db_instance" "main" {
  identifier     = "dynamic-db-sqlserver"
  engine         = "sqlserver-ex"
  engine_version = "15.00.4043.16.v1"
  instance_class = "db.t3.micro"
  
  allocated_storage = 20
  storage_encrypted = true
  
  db_name  = "DynamicDB"
  username = "sa"
  password = var.db_password
  
  vpc_security_group_ids = [aws_security_group.rds.id]
  db_subnet_group_name   = aws_db_subnet_group.main.name
  
  backup_retention_period = 7
  backup_window          = "03:00-04:00"
  maintenance_window     = "sun:04:00-sun:05:00"
  
  tags = {
    Name = "dynamic-db-sqlserver"
  }
}
```

### 📋 **Ansible Playbook**

```yaml
# ansible/deploy.yml
---
- name: Deploy Dynamic DB Connector
  hosts: production
  become: yes
  vars:
    app_name: dynamic-db-connector
    docker_image: "{{ app_name }}:{{ version | default('latest') }}"
  
  tasks:
    - name: Install Docker
      apt:
        name: docker.io
        state: present
        update_cache: yes

    - name: Start Docker service
      systemd:
        name: docker
        state: started
        enabled: yes

    - name: Pull latest images
      docker_image:
        name: "{{ docker_image }}"
        source: pull

    - name: Create application directory
      file:
        path: /opt/{{ app_name }}
        state: directory

    - name: Copy docker-compose file
      template:
        src: docker-compose.production.j2
        dest: /opt/{{ app_name }}/docker-compose.yml

    - name: Deploy application
      docker_compose:
        project_src: /opt/{{ app_name }}
        state: present
        remove_orphans: yes
```

## 📊 Monitoring & Observability

### 🔍 **Prometheus Configuration**

```yaml
# monitoring/prometheus.yml
global:
  scrape_interval: 15s

scrape_configs:
  - job_name: 'dynamic-db-backend'
    static_configs:
      - targets: ['backend:8080']
    metrics_path: '/actuator/prometheus'
    scrape_interval: 10s

  - job_name: 'rabbitmq'
    static_configs:
      - targets: ['rabbitmq:15692']

  - job_name: 'node-exporter'
    static_configs:
      - targets: ['node-exporter:9100']
```

### 📈 **Grafana Dashboard**

```json
{
  "dashboard": {
    "title": "Dynamic DB Connector Metrics",
    "panels": [
      {
        "title": "Application Health",
        "type": "stat",
        "targets": [
          {
            "expr": "up{job=\"dynamic-db-backend\"}",
            "legendFormat": "Backend Health"
          }
        ]
      },
      {
        "title": "Request Rate",
        "type": "graph",
        "targets": [
          {
            "expr": "rate(http_requests_total[5m])",
            "legendFormat": "Requests/sec"
          }
        ]
      }
    ]
  }
}
```

## 🔒 Security Hardening

### 🛡️ **Security Checklist**

- ✅ **SSL/TLS Certificates**: Use Let's Encrypt or commercial certs
- ✅ **Network Policies**: Implement K8s network policies
- ✅ **Secret Management**: Use HashiCorp Vault or cloud secret managers
- ✅ **Image Scanning**: Scan container images for vulnerabilities
- ✅ **RBAC**: Implement role-based access control
- ✅ **Firewall Rules**: Configure proper firewall rules
- ✅ **Security Headers**: Implement security headers in Nginx

### 🔐 **Nginx Security Configuration**

```nginx
# nginx/nginx.conf
server {
    listen 443 ssl http2;
    server_name yourdomain.com;

    # SSL Configuration
    ssl_certificate /etc/nginx/ssl/cert.pem;
    ssl_certificate_key /etc/nginx/ssl/key.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_ciphers ECDHE-RSA-AES256-GCM-SHA512:DHE-RSA-AES256-GCM-SHA512;

    # Security Headers
    add_header X-Frame-Options DENY;
    add_header X-Content-Type-Options nosniff;
    add_header X-XSS-Protection "1; mode=block";
    add_header Strict-Transport-Security "max-age=31536000; includeSubDomains";

    # Frontend
    location / {
        proxy_pass http://frontend:80;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
    }

    # Backend API
    location /api/ {
        proxy_pass http://backend:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

## 🔄 CI/CD Pipeline

### 🛠️ **GitHub Actions**

```yaml
# .github/workflows/deploy.yml
name: Deploy to Production

on:
  push:
    branches: [main]

jobs:
  build-and-deploy:
    runs-on: ubuntu-latest
    
    steps:
    - uses: actions/checkout@v3
    
    - name: Set up JDK 21
      uses: actions/setup-java@v3
      with:
        java-version: '21'
        distribution: 'temurin'
    
    - name: Build Backend
      run: |
        cd dynamic-db-connector
        ./mvnw clean package -DskipTests
    
    - name: Build Frontend
      run: |
        cd frontend
        npm ci
        npm run build --prod
    
    - name: Build Docker Images
      run: |
        docker build -t ${{ secrets.REGISTRY }}/backend:${{ github.sha }} ./dynamic-db-connector
        docker build -t ${{ secrets.REGISTRY }}/frontend:${{ github.sha }} ./frontend
    
    - name: Push to Registry
      run: |
        echo ${{ secrets.DOCKER_PASSWORD }} | docker login -u ${{ secrets.DOCKER_USERNAME }} --password-stdin
        docker push ${{ secrets.REGISTRY }}/backend:${{ github.sha }}
        docker push ${{ secrets.REGISTRY }}/frontend:${{ github.sha }}
    
    - name: Deploy to Kubernetes
      run: |
        echo ${{ secrets.KUBECONFIG }} | base64 -d > kubeconfig
        export KUBECONFIG=kubeconfig
        kubectl set image deployment/backend backend=${{ secrets.REGISTRY }}/backend:${{ github.sha }} -n dynamic-db-connector
        kubectl set image deployment/frontend frontend=${{ secrets.REGISTRY }}/frontend:${{ github.sha }} -n dynamic-db-connector
```

## 🚀 Deployment Scripts

### 📋 **PowerShell Deployment Script**

```powershell
# deploy_production.ps1
param(
    [string]$Environment = "production",
    [string]$Version = "latest"
)

Write-Host "🚀 Deploying Dynamic DB Connector to $Environment" -ForegroundColor Green

# Check prerequisites
if (!(Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Error "Docker is not installed or not in PATH"
    exit 1
}

# Build images
Write-Host "📦 Building Docker images..." -ForegroundColor Yellow
docker-compose -f docker-compose.production.yaml build

# Deploy services
Write-Host "🚀 Deploying services..." -ForegroundColor Yellow
docker-compose -f docker-compose.production.yaml up -d

# Health check
Write-Host "🔍 Performing health checks..." -ForegroundColor Yellow
Start-Sleep -Seconds 30

$backendHealth = Invoke-RestMethod -Uri "http://localhost:8080/actuator/health" -ErrorAction SilentlyContinue
if ($backendHealth.status -eq "UP") {
    Write-Host "✅ Backend is healthy" -ForegroundColor Green
} else {
    Write-Host "❌ Backend health check failed" -ForegroundColor Red
}

Write-Host "🎉 Deployment completed!" -ForegroundColor Green
Write-Host "🌐 Frontend: http://localhost:4200" -ForegroundColor Cyan
Write-Host "🛡️ Backend: http://localhost:8080" -ForegroundColor Cyan
Write-Host "📊 Monitoring: http://localhost:3000" -ForegroundColor Cyan
```

## 📋 Production Checklist

### ✅ **Pre-Deployment**

- [ ] **Environment Variables**: All production variables configured
- [ ] **SSL Certificates**: Valid certificates installed
- [ ] **Database**: Production database configured and accessible
- [ ] **Backups**: Backup strategy implemented
- [ ] **Monitoring**: Monitoring and alerting configured
- [ ] **Load Testing**: Performance testing completed
- [ ] **Security Scan**: Security vulnerabilities addressed

### ✅ **Post-Deployment**

- [ ] **Health Checks**: All services passing health checks
- [ ] **Functionality Test**: Core features working correctly
- [ ] **Performance**: Response times within acceptable limits
- [ ] **Logs**: Log aggregation working properly
- [ ] **Monitoring**: Metrics being collected
- [ ] **Alerts**: Alert rules configured and tested
- [ ] **Documentation**: Deployment documented

---

<div align="center">

**🚀 Ready for enterprise-scale deployment**

[![🐳 Docker](https://img.shields.io/badge/🐳-Docker%20Ready-blue?style=for-the-badge)](https://docker.com/)
[![☸️ Kubernetes](https://img.shields.io/badge/☸️-Kubernetes%20Ready-326CE5?style=for-the-badge)](https://kubernetes.io/)
[![☁️ Cloud](https://img.shields.io/badge/☁️-Multi%20Cloud-orange?style=for-the-badge)](#️-cloud-platform-deployments)

</div>
