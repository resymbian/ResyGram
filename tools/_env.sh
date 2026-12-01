#!/bin/sh
# tools/_env.sh
#
# POSIX sh counterpart of tools/_env.ps1, for machines without PowerShell.
# Sourced by tools/build.sh; every lookup here is a plain file-system probe so
# both entry points see the same toolchain.
#
# Keep the two files in step. Anything that is a *build decision* belongs in
# build.sh / build.ps1; this file only answers "where is it".
#
#   REPO_ROOT, SDK_DIR, JDK8_HOME/JDK8_JAVAC/JDK8_JAVA/JDK8_JAR/JDK8_RT
#   WTK_HOME, MICROEMU_*, PROGUARD_JAR, JSR75_STUB, PATHSEP
#   device_boot_classpath, boot_classpath_mode, build_id
#   load_telegram_secrets, load_dev_sink, load_dev_proxy, java_escape, digest

REPO_ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK_DIR="$REPO_ROOT/sdk"

case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*) PATHSEP=';' ;;
    *)                    PATHSEP=':' ;;
esac

if [ -t 1 ]; then
    C_STEP=$(printf '\033[36m'); C_OK=$(printf '\033[32m')
    C_WARN=$(printf '\033[33m'); C_BAD=$(printf '\033[31m'); C_OFF=$(printf '\033[0m')
else
    C_STEP=; C_OK=; C_WARN=; C_BAD=; C_OFF=
fi

step() { printf '%s==>%s %s\n' "$C_STEP" "$C_OFF" "$*"; }
ok()   { printf '    %sOK  %s %s\n' "$C_OK" "$C_OFF" "$*"; }
warn2() { printf '    %sWARN%s %s\n' "$C_WARN" "$C_OFF" "$*"; }
bad()  { printf '    %sFAIL%s %s\n' "$C_BAD" "$C_OFF" "$*" >&2; }

# --------------------------------------------------------------------------
# JDK 8 -- mandatory for the device profile.
#
# JDK 9+ dropped -source 1.3 / -target 1.1, which CLDC needs, so this is a
# hard requirement and not a preference. tools/bootstrap.ps1 installs into
# .tools/jdk8, so that is checked first after an explicit JDK8_HOME.
# --------------------------------------------------------------------------
jdk8_is() {
    [ -x "$1/bin/javac" ] || return 1
    "$1/bin/javac" -version 2>&1 | grep -q 'javac 1\.8'
}

resolve_jdk8() {
    for _c in ${JDK8_HOME:-} "$REPO_ROOT/.tools/jdk8" \
              /usr/lib/jvm/* /usr/java/* /opt/java/* \
              "$HOME"/.sdkman/candidates/java/* "$HOME"/.jdks/* \
              /Library/Java/JavaVirtualMachines/*; do
        [ -n "$_c" ] && [ -d "$_c" ] || continue
        if jdk8_is "$_c"; then printf '%s\n' "$_c"; return 0; fi
        if jdk8_is "$_c/Contents/Home"; then printf '%s\n' "$_c/Contents/Home"; return 0; fi
    done
    _p=$(command -v javac 2>/dev/null) || _p=""
    if [ -n "$_p" ]; then
        _c=$(cd "$(dirname "$_p")/.." && pwd)
        if jdk8_is "$_c"; then printf '%s\n' "$_c"; return 0; fi
    fi
    return 1
}

JDK8_HOME=$(resolve_jdk8) || JDK8_HOME=""
if [ -n "$JDK8_HOME" ]; then
    JDK8_JAVAC="$JDK8_HOME/bin/javac"
    JDK8_JAVA="$JDK8_HOME/bin/java"
    JDK8_JAR="$JDK8_HOME/bin/jar"
    JDK8_RT="$JDK8_HOME/jre/lib/rt.jar"
    [ -f "$JDK8_RT" ] || JDK8_RT="$JDK8_HOME/lib/rt.jar"   # JDK-image layout
else
    JDK8_JAVAC=; JDK8_JAVA=; JDK8_JAR=; JDK8_RT=
fi

# --------------------------------------------------------------------------
# Sun WTK 2.5.2_01 -- optional. When present it is the reference CLDC/MIDP API
# and the reference preverifier.
# --------------------------------------------------------------------------
resolve_wtk() {
    for _c in ${WTK_HOME:-} "$HOME/WTK2.5.2_01" "$HOME/WTK2.5.2" \
              /opt/WTK2.5.2_01 /opt/WTK2.5.2 /usr/local/WTK2.5.2_01; do
        [ -n "$_c" ] && [ -f "$_c/lib/cldcapi11.jar" ] || continue
        printf '%s\n' "$_c"; return 0
    done
    return 1
}

WTK_HOME=$(resolve_wtk) || WTK_HOME=""

# --------------------------------------------------------------------------
# Downloaded artifacts (never committed; see tools/sdk.lock.json)
# --------------------------------------------------------------------------
MICROEMU_CLDC="$SDK_DIR/microemu-cldc-2.0.4.jar"
MICROEMU_MIDP="$SDK_DIR/microemu-midp-2.0.4.jar"
MICROEMU_JAVASE="$SDK_DIR/microemu-javase-2.0.4.jar"
MICROEMU_SWING="$SDK_DIR/microemu-javase-swing-2.0.4.jar"
MICROEMU_INJECT="$SDK_DIR/microemu-injected-2.0.4.jar"
ASM_JAR="$SDK_DIR/asm-3.1.jar"

# JSR-75 FileConnection compile-time stub. Optional package: not in CLDC/MIDP,
# but tg.plat.FileStore is written against it and the handset has the real one.
# Boot classpath only - ProGuard never packages a library class.
JSR75_STUB="$REPO_ROOT/build/jsr75-stub.jar"

# Order is load-bearing, twice over: microemu-injected MUST come after
# microemu-javase (MicroEmulator refuses with "Wrong Injected class detected"),
# and asm must be present (its MIDletClassLoader rewrites bytecode).
microemu_jars() {
    printf '%s%s%s%s%s%s%s%s%s%s%s' \
        "$MICROEMU_CLDC" "$PATHSEP" "$MICROEMU_MIDP" "$PATHSEP" \
        "$MICROEMU_JAVASE" "$PATHSEP" "$MICROEMU_SWING" "$PATHSEP" \
        "$MICROEMU_INJECT" "$PATHSEP" "$ASM_JAR"
}

PROGUARD_JAR="$SDK_DIR/proguard-7.4.2/lib/proguard.jar"

# --------------------------------------------------------------------------
# -bootclasspath for the device profile.
#
#   WTK present  -> real Sun cldcapi11.jar + midpapi20.jar. Exact: javac itself
#                   rejects any J2SE-only API.
#   WTK absent   -> microemu jars supply javax.microedition.*, JDK 8 rt.jar
#                   supplies java.lang/io/util. rt.jar is a superset of CLDC,
#                   so tools/check-api.py is MANDATORY in this mode.
# --------------------------------------------------------------------------
device_boot_classpath() {
    if [ -n "$WTK_HOME" ]; then
        printf '%s%s%s%s%s' "$WTK_HOME/lib/cldcapi11.jar" "$PATHSEP" \
            "$WTK_HOME/lib/midpapi20.jar" "$PATHSEP" "$JSR75_STUB"
    else
        printf '%s%s%s%s%s%s%s' "$MICROEMU_CLDC" "$PATHSEP" "$MICROEMU_MIDP" \
            "$PATHSEP" "$JDK8_RT" "$PATHSEP" "$JSR75_STUB"
    fi
}

boot_classpath_mode() {
    if [ -n "$WTK_HOME" ]; then printf 'wtk\n'; else printf 'fallback\n'; fi
}

# Deterministic on purpose: git hash only, never a timestamp.
build_id() {
    _sha=$(git -C "$REPO_ROOT" rev-parse --short HEAD 2>/dev/null) || _sha=""
    [ -n "$_sha" ] || _sha="nogit"
    if [ -n "$(git -C "$REPO_ROOT" status --porcelain 2>/dev/null)" ]; then
        _sha="$_sha+"
    fi
    printf '%s\n' "$_sha"
}

# Escape a value for a Java string literal.
java_escape() {
    printf '%s' "$1" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g'
}

# Safe to print: proves the value was loaded without disclosing it.
digest() {
    if [ -z "$1" ]; then printf 'not set'; return; fi
    printf 'set (sha256 %s..., %s chars)' \
        "$(printf '%s' "$1" | sha256sum | cut -c1-8)" "${#1}"
}

# Flat "key: value" reader; the files are ours and one level deep, so a real
# parser would be a dependency bought for nothing. Third argument is the
# separator, ':' unless a .properties file needs '='.
kv_value() {
    [ -f "$1" ] || return 0
    _sep=${3:-:}
    while IFS= read -r _line || [ -n "$_line" ]; do
        case "$_line" in ''|'#'*) continue ;; esac
        case "$_line" in *"$_sep"*) ;; *) continue ;; esac
        _key=${_line%%"$_sep"*}
        _key=$(printf '%s' "$_key" | tr -d ' \t')
        [ "$_key" = "$2" ] || continue
        _val=${_line#*"$_sep"}
        _val=$(printf '%s' "$_val" | sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//')
        case "$_val" in
            \"*\") _val=${_val#\"}; _val=${_val%\"} ;;
            \'*\') _val=${_val#\'}; _val=${_val%\'} ;;
        esac
        printf '%s' "$_val"
        return 0
    done < "$1"
}

# --------------------------------------------------------------------------
# Telegram application identity.
#
# Precedence: TG_API_ID / TG_API_HASH environment, then secrets/telegram.yaml,
# then config/app.properties. Values are never echoed.
# --------------------------------------------------------------------------
load_telegram_secrets() {
    _env_id=${TG_API_ID:-}
    _env_hash=${TG_API_HASH:-}
    TG_API_ID=0; TG_API_HASH=""; TG_TITLE="ResyGram"; TG_NAME="j2megram"
    TG_SOURCE="none"

    if [ -n "$_env_id" ] && [ -n "$_env_hash" ]; then
        TG_API_ID=$(printf '%s' "$_env_id" | tr -cd '0-9')
        TG_API_HASH=$_env_hash
        TG_TITLE=${TG_APP_TITLE:-ResyGram}
        TG_NAME=${TG_APP_NAME:-j2megram}
        TG_SOURCE="environment"
        return 0
    fi

    _file=""
    if [ -f "$REPO_ROOT/secrets/telegram.yaml" ]; then
        _file="$REPO_ROOT/secrets/telegram.yaml"
    elif [ -f "$REPO_ROOT/config/app.properties" ]; then
        _file="$REPO_ROOT/config/app.properties"
    else
        return 0
    fi

    _sep=:
    case "$_file" in *.properties) _sep='=' ;; esac

    _v=$(kv_value "$_file" api_id "$_sep")
    if [ -n "$_v" ]; then TG_API_ID=$(printf '%s' "$_v" | tr -cd '0-9'); fi
    _v=$(kv_value "$_file" api_hash "$_sep")
    if [ -n "$_v" ]; then TG_API_HASH=$_v; fi
    _v=$(kv_value "$_file" title "$_sep")
    if [ -n "$_v" ]; then TG_TITLE=$_v; fi
    _v=$(kv_value "$_file" name "$_sep")
    if [ -n "$_v" ]; then TG_NAME=$_v; fi
    TG_SOURCE="secrets/telegram.yaml"
    [ "$_file" = "$REPO_ROOT/config/app.properties" ] && TG_SOURCE="config/app.properties"
    return 0
}

# Development report sink. Absent by default, and absent is the normal case.
load_dev_sink() {
    SINK_HOST=""; SINK_HTTP_PORT=80; SINK_TCP_PORT=8443
    SINK_TOKEN=""; SINK_DEVICE=""; SINK_SOURCE="none"
    _file="$REPO_ROOT/secrets/dev-sink.yaml"
    [ -f "$_file" ] || return 0

    _v=$(kv_value "$_file" host)
    if [ -n "$_v" ]; then SINK_HOST=$_v; fi
    _v=$(kv_value "$_file" http_port)
    if [ -n "$_v" ]; then SINK_HTTP_PORT=$(printf '%s' "$_v" | tr -cd '0-9'); fi
    _v=$(kv_value "$_file" tcp_port)
    if [ -n "$_v" ]; then SINK_TCP_PORT=$(printf '%s' "$_v" | tr -cd '0-9'); fi
    _v=$(kv_value "$_file" token)
    if [ -n "$_v" ]; then SINK_TOKEN=$_v; fi
    _v=$(kv_value "$_file" device)
    if [ -n "$_v" ]; then SINK_DEVICE=$_v; fi
    if [ -n "$SINK_HOST" ] && [ -n "$SINK_TOKEN" ]; then
        SINK_SOURCE="secrets/dev-sink.yaml"
    fi
    return 0
}

# Default MTProxy. Absent by default; a public artifact must not ship a route
# into private infrastructure.
load_dev_proxy() {
    PROXY_LINK=""; PROXY_SERVER=""; PROXY_SOURCE="none"
    _file="$REPO_ROOT/secrets/proxy.yaml"
    [ -f "$_file" ] || return 0

    _v=$(kv_value "$_file" link)
    if [ -n "$_v" ]; then
        PROXY_LINK=$_v
        PROXY_SOURCE="secrets/proxy.yaml"
        case "$_v" in
            *server=*) PROXY_SERVER=${_v#*server=}; PROXY_SERVER=${PROXY_SERVER%%&*} ;;
        esac
    fi
    return 0
}
