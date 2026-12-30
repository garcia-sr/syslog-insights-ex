#!/usr/bin/env bash
# Measures Syslog Insights Ex report times while the load test runs. Runs on the VM.
# Every 5 minutes: last-hour and last-24h reports with refresh=true (forces a real database query).
D=/tmp/si-bench
B="http://localhost:8980/opennms/rest/syslog-insights-ex"
OUT="$D/plugin.csv"
echo "ts,range,http_code,http_s,query_ms,events,distinct,groups,truncated" > "$OUT"
probe() {
  local range=$1 extra=$2 body code t
  body=$(curl -s -u admin:admin -m 900 -w '\n%{http_code} %{time_total}' "$B/report?range=$range&limit=25&refresh=true$extra")
  read code t < <(echo "$body" | tail -1)
  echo "$body" | head -n -1 | python3 -c "
import json,sys,time
try:
    r=json.load(sys.stdin); t=r['totals']
    print('%d,$range,$code,$t,%d,%d,%d,%d,%s' % (time.time(), t['queryMs'], t['events'], t['distinctMessages'], t['groups'], t['truncated']))
except Exception as e:
    print('%d,$range,$code,$t,,,,,error' % time.time())
" >> "$OUT"
}
sleep 120
while [ ! -f "$D/SENDER_DONE" ]; do
  probe 1h ""
  probe 24h ""
  for _ in $(seq 60); do [ -f "$D/SENDER_DONE" ] && break; sleep 5; done
done
