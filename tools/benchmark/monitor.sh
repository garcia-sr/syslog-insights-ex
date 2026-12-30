#!/usr/bin/env bash
# Resource monitor for the Syslog Insights Ex load test. Runs on the OpenNMS VM.
#   metrics.csv  one row every 5 s
#   top.log      `top` snapshot every 60 s (what htop would show)
#   STOP         created when a safety limit is hit; the sender polls for it
# Stops itself when /tmp/si-bench/DONE exists.
set -u
D=/tmp/si-bench
mkdir -p "$D"
OUT="$D/metrics.csv"
JPID=$(pgrep -f -- '-D_OPENNMS_LAUNCH' | head -1)
DISK=sda
MIN_FREE_GB=10

echo "ts,cpu_user,cpu_sys,cpu_iowait,cpu_idle,load1,mem_avail_mb,swap_used_mb,disk_free_gb,disk_write_kbs,java_cpu,java_rss_mb,pg_cpu,heap_used_mb,heap_max_mb,old_pct,udp_in_s,udp_rcvbuf_err,udp_in_err,max_eventid,stop" > "$OUT"

read_cpu() { awk '/^cpu /{print $2+$3, $4+$7+$8, $6, $5+$6+$2+$3+$4+$7+$8+$9}' /proc/stat; }
proc_ticks() { awk '{print $14+$15}' "/proc/$1/stat" 2>/dev/null || echo 0; }
pg_ticks() { local t=0 p; for p in $(pgrep -x postgres); do t=$((t + $(proc_ticks "$p"))); done; echo $t; }
udp() { awk '/^Udp: [0-9]/{print $2, $4, $7}' /proc/net/snmp; }   # InDatagrams InErrors RcvbufErrors
disk_w() { awk -v d=$DISK '$3==d{print $10}' /proc/diskstats; }    # sectors written

HZ=$(getconf CLK_TCK)
read pu ps pw pt < <(read_cpu)
pj=$(proc_ticks "$JPID"); pp=$(pg_ticks); read pin perr prcv < <(udp); pdw=$(disk_w)
heap_used=""; heap_max=""; old_pct=""; maxid=""; i=0; low_mem=0
while [ ! -f "$D/DONE" ]; do
  sleep 5; i=$((i + 1))
  read cu cs cw ct < <(read_cpu)
  dt=$((ct - pt)); [ $dt -le 0 ] && dt=1
  user=$(( (cu - pu) * 100 / dt )); sys=$(( (cs - ps) * 100 / dt )); iow=$(( (cw - pw) * 100 / dt )); idle=$((100 - user - sys - iow))
  cj=$(proc_ticks "$JPID"); cp=$(pg_ticks)
  # % of ONE core over the 5 s interval (200 = both cores busy)
  jcpu=$(( (cj - pj) * 100 / (HZ * 5) )); pgcpu=$(( (cp - pp) * 100 / (HZ * 5) )); [ $pgcpu -lt 0 ] && pgcpu=0
  read in err rcv < <(udp); dw=$(disk_w)
  udp_s=$(( (in - pin) / 5 )); dwk=$(( (dw - pdw) * 512 / 1024 / 5 ))
  load=$(cut -d' ' -f1 /proc/loadavg)
  mem=$(awk '/MemAvailable/{print int($2/1024)}' /proc/meminfo)
  swap=$(awk '/SwapTotal/{t=$2}/SwapFree/{f=$2}END{print int((t-f)/1024)}' /proc/meminfo)
  free_gb=$(df -BG --output=avail / | tail -1 | tr -dc 0-9)
  rss=$(awk '/VmRSS/{print int($2/1024)}' "/proc/$JPID/status" 2>/dev/null)
  if [ $((i % 3)) -eq 1 ]; then
    maxid=$(sudo -u postgres psql -d opennms -Atc "select coalesce(max(eventid),0) from events" 2>/dev/null)
  fi
  if [ $((i % 6)) -eq 1 ]; then
    # jstat -gc columns: S0C S1C S0U S1U EC EU OC OU ... (KB)
    read heap_used heap_max old_pct < <(sudo -u opennms jstat -gc "$JPID" 2>/dev/null | awk 'NR==2{u=$3+$4+$6+$8; c=$1+$2+$5+$7; printf "%d %d %d\n", u/1024, c/1024, ($7>0? $8*100/$7 : 0)}')
  fi
  if [ $((i % 12)) -eq 1 ]; then
    { echo "=== $(date '+%H:%M:%S')"; top -b -n1 -o %CPU -w 140 | head -16; } >> "$D/top.log"
  fi
  # Safety limits
  stop=""
  [ "${free_gb:-99}" -lt $MIN_FREE_GB ] && stop="disk free ${free_gb}GB < ${MIN_FREE_GB}GB"
  if [ "${mem:-999}" -lt 120 ]; then low_mem=$((low_mem + 1)); else low_mem=0; fi
  [ $low_mem -ge 6 ] && stop="memory available < 120MB for 30s"
  [ -d "/proc/$JPID" ] || stop="OpenNMS java process gone"
  if [ -n "$stop" ] && [ ! -f "$D/STOP" ]; then echo "$(date '+%F %T') $stop" > "$D/STOP"; fi
  echo "$(date +%s),$user,$sys,$iow,$idle,$load,$mem,$swap,$free_gb,$dwk,$jcpu,$rss,$pgcpu,$heap_used,$heap_max,$old_pct,$udp_s,$rcv,$err,$maxid,$( [ -f "$D/STOP" ] && echo 1 || echo 0)" >> "$OUT"
  pu=$cu; ps=$cs; pw=$cw; pt=$ct; pj=$cj; pp=$cp; pin=$in; pdw=$dw
done
