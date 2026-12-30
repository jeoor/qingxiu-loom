#!/usr/bin/env bash
# 仅首次安装生成。已有数据库卷和加密会话依赖原密钥。
set -euo pipefail
cd "$(dirname "$0")/../.."
if [[ -e .env || -L .env ]]; then
    echo '已存在 .env，保留原文件。' >&2
    exit 1
fi
umask 077
set -C
root=$(openssl rand -hex 32)
migrate=$(openssl rand -hex 32)
app=$(openssl rand -hex 32)
token=$(openssl rand -hex 32)
chat=$(openssl rand -base64 32)
cat > .env <<ENV
MYSQL_ROOT_PASSWORD=$root
MIGRATE_PASSWORD=$migrate
DB_PASSWORD=$app
WEB_PORT=8080
AGENT_INTERNAL_TOKEN=$token
CHAT_ENCRYPTION_KEY=$chat
DEEPSEEK_API_KEY=
ENV
