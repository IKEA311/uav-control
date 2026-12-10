#!/usr/bin/env bash
# 生成 MQTT 链路用的证书：CA、Broker 服务端证书、客户端证书，
# 以及 Java 侧用的 PKCS12 信任库与客户端密钥库。
#
# 用法：scripts/gen-mqtt-certs.sh [输出目录，默认 ./data/mqtt-certs]
#
# 演示环境自签即可；生产环境应换成企业内部 CA 签发的证书，设备每台一张客户端证书。
set -euo pipefail

OUT="${1:-./data/mqtt-certs}"
PASS="${MQTT_CERT_PASSWORD:-uav-mqtt}"
mkdir -p "$OUT"
cd "$OUT"

if [ -f ca.crt ] && [ -f server.crt ] && [ -f client.p12 ]; then
  echo "证书已存在于 $OUT，跳过生成"
  exit 0
fi

# CA
openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
  -keyout ca.key -out ca.crt -subj "/CN=uav-mqtt-ca" 2>/dev/null

# Broker 服务端证书，带 SAN，客户端校验主机名时用得上
openssl req -newkey rsa:2048 -nodes -keyout server.key -out server.csr \
  -subj "/CN=localhost" 2>/dev/null
cat > server.ext <<'EOF'
subjectAltName=DNS:localhost,DNS:mosquitto,DNS:broker,IP:127.0.0.1
extendedKeyUsage=serverAuth
EOF
openssl x509 -req -in server.csr -CA ca.crt -CAkey ca.key -CAcreateserial \
  -days 3650 -out server.crt -extfile server.ext 2>/dev/null

# 客户端证书（网关与机载端）
openssl req -newkey rsa:2048 -nodes -keyout client.key -out client.csr \
  -subj "/CN=uav-device" 2>/dev/null
cat > client.ext <<'EOF'
extendedKeyUsage=clientAuth
EOF
openssl x509 -req -in client.csr -CA ca.crt -CAkey ca.key -CAcreateserial \
  -days 3650 -out client.crt -extfile client.ext 2>/dev/null

# Java 侧：信任库只放 CA，密钥库放客户端证书与私钥
keytool -importcert -noprompt -alias uav-mqtt-ca -file ca.crt \
  -keystore truststore.p12 -storetype PKCS12 -storepass "$PASS" >/dev/null
openssl pkcs12 -export -inkey client.key -in client.crt -name uav-device \
  -out client.p12 -passout "pass:$PASS" 2>/dev/null

rm -f server.csr client.csr server.ext client.ext ca.srl
chmod 600 ./*.key
echo "证书已生成到 $OUT （口令：$PASS）"
ls -1 "$OUT"
