#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$(mktemp -d)"
trap 'rm -rf -- "$test_dir"' EXIT
source_dir="$project_dir/app/src/main/java/cn/edu/ustc/scheduler"
javac -encoding UTF-8 -Xlint:all -d "$test_dir" \
  "$source_dir/Task.java" \
  "$source_dir/RuleParser.java" \
  "$source_dir/DailyPlanner.java" \
  "$project_dir/tests/core/CoreTest.java"
java -cp "$test_dir" cn.edu.ustc.scheduler.CoreTest
