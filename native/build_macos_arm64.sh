#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SRC_DIR="${SCRIPT_DIR}/src"
SOURCE_FILE="${SRC_DIR}/metal_bridge_stub.mm"
OUTPUT_FILE="${SRC_DIR}/librunelite_metal.dylib"

if [[ ! -f "${SOURCE_FILE}" ]]; then
  echo "Source file not found: ${SOURCE_FILE}" >&2
  exit 1
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
  if command -v /usr/libexec/java_home >/dev/null 2>&1; then
    JAVA_HOME="$(/usr/libexec/java_home)"
  else
    echo "JAVA_HOME is not set and /usr/libexec/java_home is unavailable." >&2
    exit 1
  fi
fi

if [[ ! -d "${JAVA_HOME}/include" || ! -d "${JAVA_HOME}/include/darwin" ]]; then
  echo "JNI include directories not found under JAVA_HOME=${JAVA_HOME}" >&2
  exit 1
fi

clang++ -arch arm64 \
  -dynamiclib \
  -fPIC \
  -O2 \
  -std=c++17 \
  -I"${JAVA_HOME}/include" \
  -I"${JAVA_HOME}/include/darwin" \
  -L"${JAVA_HOME}/lib" \
  -ljawt \
  -o "${OUTPUT_FILE}" \
  -framework Foundation \
  -framework AppKit \
  -framework QuartzCore \
  -framework Metal \
  "${SOURCE_FILE}"

echo "Built ${OUTPUT_FILE}"
