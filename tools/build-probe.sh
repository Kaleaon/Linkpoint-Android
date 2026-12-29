#!/usr/bin/env bash
# Run from the Linkpoint project root on Linux. Keep logs outside build/ for later inspection.
# From the project root, run bash tools/build-probe.sh baseline or shared.
# Inspect with bash tools/build-probe.sh status. Requires Bash, flock and ps.
# Shared mode uses one JVM for Gradle and Kotlin. Override the heap via HEAP_MB.
# Compare memory.events deltas within a run. Counters cover the whole cgroup.
set -eu
dir=.gradle/linkpoint-probe
mkdir -p "$dir"
case "${1:-status}" in
 status)
   for f in state memory.log build.log; do
     if test -f "$dir/$f"; then tail -n 6 "$dir/$f"; fi
   done
   exit 0;;
 baseline|shared) mode=$1;;
 *) echo "Usage: bash build-probe.sh [baseline|shared|status]" >&2; exit 2;;
esac
test -f ./gradlew || { echo "Run from the Android project root"; exit 2; }
exec 9>"$dir/lock"
flock -n 9 || { echo "Probe already active"; exit 1; }
run=$(mktemp -d "$dir/run.XXXXXXXX")
for f in state memory.log build.log; do
 touch "$run/$f"
 ln -sfn "${run##*/}/$f" "$dir/$f"
done
echo "Started $mode $(date -u) $run" > "$run/state"
cg=/sys/fs/cgroup
sample() {
 printf '%s ' "$(date -u +%FT%TZ)"
 for f in memory.max memory.current memory.peak memory.events; do
  if test -r "$cg/$f"; then printf '%s=' "$f"; tr '\n' ',' < "$cg/$f"; fi
 done
 ps -C java -o rss= 2>/dev/null | awk '{s+=$1}END{print " java_rss_kib=" s+0}'
}
args=(--console=plain --max-workers=1 --no-parallel -Plinkpoint.skipNativeBuild=true -Plinkpoint.enableSpotless=false)
if test "$mode" = shared; then
 args+=(-Pkotlin.compiler.execution.strategy=in-process "-Dorg.gradle.jvmargs=-Xmx${HEAP_MB:-2560}m -XX:MaxMetaspaceSize=640m -XX:+UseG1GC -Dfile.encoding=UTF-8")
fi
sample >> "$run/memory.log"
bash ./gradlew :app:compileDebugKotlin "${args[@]}" > "$run/build.log" 2>&1 9>&- &
pid=$!
echo "Gradle client PID $pid" >> "$run/state"
while kill -0 "$pid" 2>/dev/null; do sleep 5; sample >> "$run/memory.log"; done
result=0
wait "$pid" || result=$?
echo "Finished $(date -u) exit=$result" >> "$run/state"
exit "$result"
