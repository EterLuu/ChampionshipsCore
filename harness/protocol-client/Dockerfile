FROM node:24-bookworm-slim

ENV NODE_ENV=production
WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund \
    && npm cache clean --force

COPY bin ./bin
COPY src ./src
COPY test ./test
COPY README.md ./README.md

RUN chmod +x /app/bin/cc-botctl \
    && mkdir -p /app/reports /tmp/cc-bot \
    && chown -R node:node /app /tmp/cc-bot

USER node
ENTRYPOINT ["node", "src/cli.js"]
