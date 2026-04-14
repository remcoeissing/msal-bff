# syntax=docker/dockerfile:1

# Build stage: install dependencies and produce static assets without needing Node locally
FROM node:18-alpine AS build
WORKDIR /app

COPY package*.json ./
RUN npm install --package-lock-only
RUN npm ci

COPY . .
RUN npm run build

# Runtime stage: serve the compiled assets through nginx and proxy /api traffic to the backend container
FROM nginx:1.25-alpine AS production

COPY nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/build /usr/share/nginx/html

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
