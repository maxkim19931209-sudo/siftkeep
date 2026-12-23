#!/usr/bin/env bash
# 发版校验：tag 必须等于 v${VERSION_NAME}，且 VERSION_CODE 严格大于上一个 v* tag 中的值
set -euo pipefail

read_prop() { grep "^$1=" "${2:-version.properties}" | cut -d= -f2 | tr -d '[:space:]'; }

code="$(read_prop VERSION_CODE)"
name="$(read_prop VERSION_NAME)"
tag="${GITHUB_REF_NAME:?缺少 GITHUB_REF_NAME}"

if [ "v${name}" != "${tag}" ]; then
  echo "::error::tag ${tag} 与 VERSION_NAME=${name} 不一致"; exit 1
fi

prev="$(git describe --tags --abbrev=0 --match 'v*' "${tag}^" 2>/dev/null || true)"
if [ -n "${prev}" ]; then
  prev_code="$(git show "${prev}:version.properties" | grep '^VERSION_CODE=' | cut -d= -f2 | tr -d '[:space:]')"
  if [ "${code}" -le "${prev_code}" ]; then
    echo "::error::VERSION_CODE=${code} 必须大于上一个版本 ${prev} 的 ${prev_code}"; exit 1
  fi
  echo "versionCode ${prev_code} -> ${code}"
else
  echo "首个发布版本，versionCode=${code}"
fi
