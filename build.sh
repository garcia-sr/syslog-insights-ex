#!/usr/bin/env bash
# Builds syslog-insights-ex.kar. Run it on the OpenNMS server (or any Linux/macOS machine with a JDK).
#
#   ./build.sh            build only
#   ./build.sh --install  build, then copy the .kar into OpenNMS' deploy folder (uses sudo)
#
# Needs: a Java 17+ JDK (javac, not just the runtime) and internet access. Maven and Node.js are
# downloaded automatically into ~/.m2 and plugin/ui/node; nothing is installed system-wide.
set -euo pipefail
cd "$(dirname "$0")"

install=false
if [[ "${1:-}" == "--install" ]]; then
  install=true
  shift
fi

if ! command -v javac >/dev/null 2>&1 && [[ ! -x "${JAVA_HOME:-/nonexistent}/bin/javac" ]]; then
  cat >&2 <<'EOF'
A Java compiler (javac) was not found. OpenNMS only needs the Java runtime, but building needs the JDK:
  RHEL / Rocky / Alma:  sudo dnf install java-17-openjdk-devel   (or java-21-openjdk-devel)
  Debian / Ubuntu:      sudo apt install openjdk-17-jdk-headless (or openjdk-21-jdk-headless)
EOF
  exit 1
fi

# Keep the build small next to a running OpenNMS.
export MAVEN_OPTS="${MAVEN_OPTS:--Xmx512m}"
./mvnw -B -ntp clean install "$@"

kar="$(pwd)/assembly/target/syslog-insights-ex.kar"
echo
echo "Built: $kar"

if $install; then
  deploy="${OPENNMS_HOME:-/opt/opennms}/deploy"
  sudo cp "$kar" "$deploy/"
  sudo chown --reference="$deploy" "$deploy/syslog-insights-ex.kar" 2>/dev/null || true
  echo "Copied to $deploy. OpenNMS loads it within a few seconds; no restart needed."
  echo "Open the web UI and choose Plugins > Syslog Insights Ex."
else
  echo "Install with: sudo cp $kar \${OPENNMS_HOME:-/opt/opennms}/deploy/"
fi
