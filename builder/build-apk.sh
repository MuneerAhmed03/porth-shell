#!/usr/bin/env bash
set -euo pipefail

INPUT_DIR="${PORTH_INPUT_DIR:-/work/input}"
OUTPUT_DIR="${PORTH_OUTPUT_DIR:-/work/output}"
METADATA_PATH="${PORTH_METADATA_PATH:-${INPUT_DIR}/porth-build.json}"
WEB_DIST_DIR="${PORTH_WEB_DIST_DIR:-${INPUT_DIR}/dist}"
SHELL_TEMPLATE_DIR="${PORTH_SHELL_TEMPLATE_DIR:-/opt/porth/porth-shell}"

err() {
  echo "porth-builder: $*" >&2
  exit 1
}

require_file() {
  local file="$1"
  [[ -f "$file" ]] || err "Missing required file: $file"
}

require_dir() {
  local dir="$1"
  [[ -d "$dir" ]] || err "Missing required directory: $dir"
}

require_cmd() {
  local cmd="$1"
  command -v "$cmd" >/dev/null 2>&1 || err "Required command not found in image: $cmd"
}

json_read() {
  local key="$1"
  jq -er "$key" "$METADATA_PATH"
}

validate_package_name() {
  local value="$1"
  if [[ "${#value}" -gt 255 ]]; then
    err "packageName exceeds 255 chars."
  fi
  if [[ ! "$value" =~ ^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$ ]]; then
    err "Invalid packageName: $value"
  fi
}

validate_version_name() {
  local value="$1"
  if [[ -z "$value" || "${#value}" -gt 64 ]]; then
    err "versionName must be 1..64 characters."
  fi
}

xml_escape() {
  local value="$1"
  value="${value//&/&amp;}"
  value="${value//</&lt;}"
  value="${value//>/&gt;}"
  value="${value//\"/&quot;}"
  value="${value//\'/&apos;}"
  printf '%s' "$value"
}

verify_package_name() {
  local final_apk="$1"
  local package_name="$2"
  local badging
  if ! badging="$(aapt dump badging "$final_apk" 2>&1)"; then
    printf '%s\n' "$badging" >&2
    err "aapt dump badging failed."
  fi
  grep -q "package: name='${package_name}'" <<< "$badging" \
    || err "Final APK package name does not match expected packageName."
}

main() {
  require_cmd jq
  require_cmd zipalign
  require_cmd apksigner
  require_cmd aapt

  require_file "$METADATA_PATH"
  require_dir "$WEB_DIST_DIR"
  require_dir "$SHELL_TEMPLATE_DIR"

  mkdir -p "$OUTPUT_DIR"
  rm -f "$OUTPUT_DIR/app.apk" "$OUTPUT_DIR/app-aligned.apk" "$OUTPUT_DIR/app-release-unsigned.apk" "$OUTPUT_DIR/build-report.json"

  local package_name app_label version_name version_code keystore_path keystore_alias webview_debug dev_url
  package_name="$(json_read '.packageName')"
  app_label="$(json_read '.appLabel')"
  version_name="$(json_read '.versionName')"
  version_code="$(json_read '.versionCode')"
  keystore_path="$(json_read '.keystore.path')"
  keystore_alias="$(json_read '.keystore.alias')"
  webview_debug="$(jq -r '.webViewDebug // false' "$METADATA_PATH")"
  dev_url="$(jq -r '.devUrl // ""' "$METADATA_PATH")"
  [[ "$keystore_path" =~ ^release\.(p12|jks|pfx)$ ]] || err "Invalid signing format."
  [[ "$version_name" =~ ^[a-zA-Z0-9.+_-]+$ ]] || err "Invalid versionName."

  [[ "$version_code" =~ ^[0-9]+$ ]] || err "versionCode must be a positive integer."
  (( version_code > 0 )) || err "versionCode must be > 0."
  [[ -n "$app_label" ]] || err "appLabel must not be empty."
  [[ "${#app_label}" -le 64 ]] || err "appLabel must be <= 64 characters."
  validate_package_name "$package_name"
  validate_version_name "$version_name"
  case "$webview_debug" in
    true|false) ;;
    *) err "webViewDebug must be boolean true/false." ;;
  esac
  if [[ -n "$dev_url" && ! "$dev_url" =~ ^https?:// ]]; then
    err "devUrl must be an http(s) URL."
  fi

  local shell_dir
  build_root="$(mktemp -d /tmp/porth-shell-build.XXXXXX)"
  trap 'rm -rf "$build_root"' EXIT
  keystore_path="${build_root}/${keystore_path}"

  shell_dir="${build_root}/porth-shell"
  cp -R "${SHELL_TEMPLATE_DIR}" "$shell_dir"

  local app_build_file app_manifest_file strings_file
  app_build_file="${shell_dir}/app/build.gradle.kts"
  app_manifest_file="${shell_dir}/app/src/main/AndroidManifest.xml"
  strings_file="${shell_dir}/app/src/main/res/values/strings.xml"

  require_file "$app_build_file"
  require_file "$app_manifest_file"
  require_file "$strings_file"

  sed -i \
    -e "s|^\\([[:space:]]*applicationId = \\).*|\\1\"${package_name}\"|" \
    -e "s|^\\([[:space:]]*versionCode = \\).*|\\1${version_code}|" \
    -e "s|^\\([[:space:]]*versionName = \\).*|\\1\"${version_name}\"|" \
    -e "s|^[[:space:]]*buildConfigField(\"boolean\", \"PORTH_WEBVIEW_DEBUG\", \".*\")|        buildConfigField(\"boolean\", \"PORTH_WEBVIEW_DEBUG\", \"${webview_debug}\")|" \
    "$app_build_file"

  sed -i \
    -e 's|android:label="[^"]*"|android:label="@string/app_name"|' \
    "$app_manifest_file"

  cat > "$strings_file" <<EOF
<resources>
    <string name="app_name">$(xml_escape "$app_label")</string>
</resources>
EOF

  mkdir -p "${shell_dir}/app/src/main/assets"
  find "${shell_dir}/app/src/main/assets" -mindepth 1 -maxdepth 1 -exec rm -rf {} +
  cp -R "${WEB_DIST_DIR}/." "${shell_dir}/app/src/main/assets/"
  rm -f "${shell_dir}/app/src/main/assets/porth-config.json"
  if [[ -n "$dev_url" ]]; then
    if [[ "$dev_url" =~ ^http://([a-zA-Z0-9.-]+)(:[0-9]+)?/?$ ]]; then
      cat > "${shell_dir}/app/src/main/res/xml/network_security_config.xml" <<EOF
<network-security-config>
  <base-config cleartextTrafficPermitted="false" />
  <domain-config cleartextTrafficPermitted="true"><domain includeSubdomains="false">${BASH_REMATCH[1]}</domain></domain-config>
</network-security-config>
EOF
    elif [[ "$dev_url" != https://* ]]; then
      err "Invalid development origin"
    fi
    jq -n --arg devUrl "$dev_url" '{ devUrl: $devUrl }' \
      > "${shell_dir}/app/src/main/assets/porth-config.json"
  fi

  python3 "${shell_dir}/builder/identity.py" "$METADATA_PATH" "${shell_dir}/app/src/main"

  printf "sdk.dir=%s\n" "${ANDROID_SDK_ROOT}" > "${shell_dir}/local.properties"

  (
    cd "$shell_dir"
    cache_flag=--no-build-cache
    if [[ -n "${PORTH_BUILD_CACHE_DIR:-}" ]]; then
      cache_flag=--build-cache
    fi
    ./gradlew --no-daemon --console=plain "$cache_flag" clean :app:assembleRelease </dev/null || err "Gradle build failed."
  )

  local unsigned_apk aligned_apk final_apk
  unsigned_apk="${shell_dir}/app/build/outputs/apk/release/app-release-unsigned.apk"
  aligned_apk="${OUTPUT_DIR}/app-aligned.apk"
  final_apk="${OUTPUT_DIR}/app.apk"

  require_file "$unsigned_apk"
  cp "$unsigned_apk" "${OUTPUT_DIR}/app-release-unsigned.apk"

  zipalign -f -p 4 "$unsigned_apk" "$aligned_apk"

  local ks_type=""
  case "${keystore_path}" in
    *.p12|*.P12|*.pfx|*.PFX) ks_type="PKCS12" ;;
    *.jks|*.JKS) ks_type="JKS" ;;
  esac

  # Consume secrets only after Gradle finishes. Never include them in the
  # mounted project, build metadata, environment or process arguments.
  # Scope the private umask to the secret files. On Docker Desktop the
  # bind-mounted APK belongs to the host user and must remain readable by
  # the container's verification process.
  (
    umask 077
    IFS= read -r signing || err "Signing input missing. Update porth-cli."
    jq -er '.data' <<< "$signing" | base64 -d > "$keystore_path"
    jq -er '.storePassword' <<< "$signing" > "$build_root/store.pass"
    jq -er '.keyPassword' <<< "$signing" > "$build_root/key.pass"
  )
  apksigner sign \
    --ks "$keystore_path" \
    ${ks_type:+--ks-type "$ks_type"} \
    --ks-key-alias "$keystore_alias" \
    --ks-pass "file:$build_root/store.pass" \
    --key-pass "file:$build_root/key.pass" \
    --out "$final_apk" \
    "$aligned_apk"

  apksigner verify --verbose "$final_apk"
  verify_package_name "$final_apk" "$package_name"

  jq -n \
    --arg status "ok" \
    --arg apkPath "app.apk" \
    --arg unsignedApkPath "app-release-unsigned.apk" \
    --arg alignedApkPath "app-aligned.apk" \
    --arg packageName "${package_name}" \
    --argjson versionCode "${version_code}" \
    --arg versionName "${version_name}" \
    --argjson webViewDebug "${webview_debug}" \
    --arg devUrl "${dev_url}" \
    '{
      status: $status,
      apkPath: $apkPath,
      unsignedApkPath: $unsignedApkPath,
      alignedApkPath: $alignedApkPath,
      packageName: $packageName,
      versionCode: $versionCode,
      versionName: $versionName,
      webViewDebug: $webViewDebug,
      devUrl: (if $devUrl == "" then null else $devUrl end)
    }' > "${OUTPUT_DIR}/build-report.json"

  echo "porth-builder: APK ready at ${final_apk}"
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
  main "$@"
fi
