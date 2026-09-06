#!/usr/bin/env bash
set -euo pipefail

# Reset demo transactional data while keeping account/role master data.
# Usage:
#   CONFIRM_RESET=yes DB_URL='jdbc:mysql://localhost:3306/cinema?...' DB_USERNAME= DB_PASSWORD= ./scripts/reset-dev-demo-data.sh

db_url="${DB_URL:-}"
db_user="${DB_USERNAME:-}"
db_pass="${DB_PASSWORD:-}"
confirm_reset="${CONFIRM_RESET:-no}"

if [[ -z "${db_url}" || -z "${db_user}" ]]; then
  echo "請先設定 DB_URL 與 DB_USERNAME（以及需要時 DB_PASSWORD）"
  exit 2
fi

if [[ "${confirm_reset}" != "yes" ]]; then
  echo "拒絕重置：請明確設定 CONFIRM_RESET=yes"
  exit 2
fi

connection="${db_url#jdbc:mysql://}"
if [[ "${connection}" == "${db_url}" || "${connection}" != */* ]]; then
  echo "無法從 DB_URL 解析資料庫名稱：${db_url}"
  exit 2
fi
authority="${connection%%/*}"
database_and_query="${connection#*/}"
db_name="${database_and_query%%\?*}"

if [[ "${authority}" == *:* ]]; then
  db_host="${authority%:*}"
  db_port="${authority##*:}"
else
  db_host="${authority}"
  db_port="3306"
fi

if [[ "${db_host}" != "localhost" && "${db_host}" != "127.0.0.1" ]]; then
  echo "拒絕重置非本機資料庫：${db_host}"
  exit 2
fi
if [[ ! "${db_port}" =~ ^[0-9]+$ || ! "${db_name}" =~ ^[A-Za-z0-9_]+$ ]]; then
  echo "DB_URL 的 port 或資料庫名稱格式不合法：${db_url}"
  exit 2
fi
if [[ "${db_name,,}" == *prod* || "${db_name,,}" == *production* ]]; then
  echo "拒絕重置疑似 production 資料庫：${db_name}"
  exit 2
fi

mysql_cmd=(
  mysql
  --host="${db_host}"
  --port="${db_port}"
  --user="${db_user}"
  "${db_name}"
)
export MYSQL_PWD="${db_pass}"
trap 'unset MYSQL_PWD' EXIT

echo "重置資料庫 ${db_name} (${db_host}:${db_port}) 的 demo 交易資料..."
"${mysql_cmd[@]}" <<'SQL'
SET FOREIGN_KEY_CHECKS = 0;
TRUNCATE TABLE order_side_effect_outbox;
TRUNCATE TABLE payment_idempotency;
TRUNCATE TABLE payment_transactions;
TRUNCATE TABLE member_screening_quota_slots;
TRUNCATE TABLE member_order_items;
TRUNCATE TABLE member_tickets;
TRUNCATE TABLE member_orders;
TRUNCATE TABLE notifications;
TRUNCATE TABLE member_point_ledger;
TRUNCATE TABLE member_point_balance;
TRUNCATE TABLE member_point_redemptions;
TRUNCATE TABLE maintenance_requests;
DELETE FROM employee_todos WHERE todo_date >= CURRENT_DATE - INTERVAL 30 DAY;
SET FOREIGN_KEY_CHECKS = 1;
SQL
unset MYSQL_PWD
trap - EXIT

echo "完成：交易資料已清空（members/employee/roles/movie 設定保留）。"
