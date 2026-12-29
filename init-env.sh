#!/usr/bin/env bash
# Generates a .env file with random database and admin passwords.
# Run once before first `docker compose up`.
# Will NOT overwrite an existing .env file unless --force is passed.

set -euo pipefail

ENV_FILE=".env"

if [ -f "$ENV_FILE" ] && [ "${1:-}" != "--force" ]; then
    echo ".env already exists. Use --force to regenerate."
    exit 1
fi

gen_password() {
    od -An -N24 -tx1 /dev/urandom | tr -d ' \n'
}

read -r -p "Initial admin email: " ADMIN_EMAIL

if [[ ! "$ADMIN_EMAIL" =~ ^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]]; then
    echo "Please enter a valid admin email address." >&2
    exit 1
fi

ROOT_PASS=$(gen_password)
DB_PASS=$(gen_password)
ADMIN_PASS=$(gen_password)

cat > "$ENV_FILE" <<EOF
# MySQL
MYSQL_ROOT_PASSWORD=${ROOT_PASS}
DB_NAME=secure_clipboard
DB_USER=clipboard_user
DB_PASSWORD=${DB_PASS}
MYSQL_PORT=3306

# Redis
REDIS_HOST=redis
REDIS_PORT=6379

# Application
SERVER_PORT=8080
CLIPBOARD_TTL_HOURS=24
CHUNK_SIZE=1048576
MAX_TEXT_SIZE=10485760
MAX_FILE_SIZE=524288000

# Initial built-in administrator
ADMIN_EMAIL=${ADMIN_EMAIL}
ADMIN_PASSWORD=${ADMIN_PASS}

# Spring profile
SPRING_PROFILES_ACTIVE=default
EOF

echo ".env created successfully."
echo "Initial admin email: ${ADMIN_EMAIL}"
echo "Initial admin password: ${ADMIN_PASS}"
echo "Save the admin password securely. It will not be shown again."
