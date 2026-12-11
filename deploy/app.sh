#!/usr/bin/env bash
# 线上一键启停脚本，固定操作 current 指向的版本。
set -euo pipefail

cd /opt/careerpilot/current

# 带上线上编排文件和密钥配置调用 docker compose。
compose() {
  sudo docker compose -f compose.prod.yml --env-file .env.prod "$@"
}

action="${1:-}"
shift || true

case "$action" in
  # --wait 会等到所有容器健康才返回，启动失败时退出码非 0。
  start)   compose up -d --wait "$@" && compose ps ;;
  # 只停容器不删除，数据卷不受影响。
  stop)    compose stop "$@" ;;
  restart) compose restart "$@" && compose ps ;;
  status)  compose ps ;;
  logs)    compose logs -f --tail 100 "$@" ;;
  *)
    echo "用法: $0 {start|stop|restart|status|logs} [服务名...]"
    echo "例子: $0 restart frontend    $0 logs backend"
    exit 1
    ;;
esac
