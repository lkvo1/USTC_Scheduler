#!/usr/bin/env bash
set -euo pipefail

project_dir="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
# Use one JDK for both tools when JAVA_HOME is set; PATH may mix javac and java versions.
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac_bin="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
task_sdk_dir="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -f "$project_dir/local.properties" ]]; then
  while IFS='=' read -r property value; do
    if [[ "$property" == "sdk.dir" ]]; then
      task_sdk_dir="${value%$'\r'}"
      break
    fi
  done < "$project_dir/local.properties"
fi
task_sdk_dir="${task_sdk_dir:-$project_dir/.tools/android-sdk}"
android_jar="${ANDROID_JAR:-$task_sdk_dir/platforms/android-35/android.jar}"
if [[ ! -f "$android_jar" ]]; then
  printf '%s\n' '未找到 Android SDK API 35 的 android.jar。' \
    '请配置 local.properties 的 sdk.dir、ANDROID_SDK_ROOT，或用 ANDROID_JAR 指定文件后重试。' >&2
  exit 2
fi

test_dir="$(mktemp -d)"
cleanup() { find "$test_dir" -depth -delete; }
trap cleanup EXIT
source_dir="$project_dir/app/src/main/java/cn/edu/ustc/scheduler"
rules_dir="$project_dir/core/rules/src/main/java/cn/edu/ustc/scheduler"
rules_test_dir="$project_dir/core/rules/src/test/java/cn/edu/ustc/scheduler"
"$javac_bin" -encoding UTF-8 -cp "$android_jar" -d "$test_dir" \
  "$rules_dir/ChatAnalyzer.java" \
  "$rules_dir/LiveCloudThrottle.java" \
  "$source_dir/ModelClient.java" \
  "$rules_test_dir/ChatAnalyzerTest.java" \
  "$rules_test_dir/LiveCloudThrottleTest.java" \
  "$project_dir/tests/chat/ModelClientEndpointTest.java"
# Windows JVMs (Git Bash, MSYS, Cygwin) need native paths joined with ';'.
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) class_path="$(cygpath -w "$test_dir");$(cygpath -w "$android_jar")" ;;
  *) class_path="$test_dir:$android_jar" ;;
esac
"$java_bin" -cp "$class_path" cn.edu.ustc.scheduler.ChatAnalyzerTest
"$java_bin" -cp "$class_path" cn.edu.ustc.scheduler.ModelClientEndpointTest
"$java_bin" -cp "$class_path" cn.edu.ustc.scheduler.LiveCloudThrottleTest
