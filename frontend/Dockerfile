# build
FROM node:20 as build
WORKDIR /app
COPY package*.json ./
RUN npm install
COPY . .
# angular build -> static files
RUN npm run build

# serve
FROM nginx:alpine
# copy built files
COPY --from=build /app/dist/frontend/browser/* /usr/share/nginx/html/
# nginx conf
COPY nginx.conf /etc/nginx/conf.d/default.conf
# expose 80
EXPOSE 80
