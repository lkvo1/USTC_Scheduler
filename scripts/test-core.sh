#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
# Use one JDK for both tools when JAVA_HOME is set; PATH may mix javac and java versions.
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac_bin="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
test_dir="$(mktemp -d)"
trap 'rm -rf -- "$test_dir"' EXIT
source_dir="$project_dir/core/rules/src/main/java/cn/edu/ustc/scheduler"
test_source_dir="$project_dir/core/rules/src/test/java/cn/edu/ustc/scheduler"
"$javac_bin" -encoding UTF-8 -Xlint:all -d "$test_dir" \
  "$source_dir/Task.java" \
  "$source_dir/RuleParser.java" \
  "$source_dir/DailyPlanner.java" \
  "$test_source_dir/CoreTest.java"
"$java_bin" -cp "$test_dir" cn.edu.ustc.scheduler.CoreTest
