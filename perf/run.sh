#!/usr/bin/env bash
# 性能基准：200 QPS 管理侧接口 + 100 台 1 Hz 加密上报，跑完出 HTML 报告。
#
# 用法：
#   bash perf/run.sh                       # 默认压 127.0.0.1:8080，120 秒
#   HOST=127.0.0.1 PORT=8080 DURATION=300 bash perf/run.sh
#
# 依赖：JMeter 5.6（jmeter 在 PATH 里），被测服务已启动，且 KeyStore 路径与口令对得上。
set -euo pipefail

HOST="${HOST:-127.0.0.1}"
PORT="${PORT:-8080}"
DURATION="${DURATION:-120}"
KEYSTORE_PATH="${KEYSTORE_PATH:-./data/uav-keystore.jceks}"
KEYSTORE_PASSWORD="${KEYSTORE_PASSWORD:-uav-control-keystore}"
OUT="${OUT:-perf/result.jtl}"
REPORT="${REPORT:-perf/report}"

rm -f "$OUT"
rm -rf "$REPORT"

jmeter -n -t perf/uav-control.jmx -l "$OUT" -e -o "$REPORT" \
  -Jhost="$HOST" -Jport="$PORT" -Jduration="$DURATION" \
  -JkeystorePath="$KEYSTORE_PATH" -JkeystorePassword="$KEYSTORE_PASSWORD"

echo "结果文件：$OUT"
echo "HTML 报告：$REPORT/index.html"
