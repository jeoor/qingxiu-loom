#!/usr/bin/env bash
# MySQL 官方入口已创建迁移账号。应用账号仅授予业务库的读写权限。
if [[ ! $DB_PASSWORD =~ ^[0-9a-fA-F]{64}$ ]]; then
    echo 'DB_PASSWORD 必须是 64 位十六进制字符串。' >&2
    exit 1
fi
MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --protocol=socket -uroot <<SQL
CREATE USER 'qingxiu'@'%' IDENTIFIED BY '$DB_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE ON \`qingxiu\\_dna\`.* TO 'qingxiu'@'%';
SQL
