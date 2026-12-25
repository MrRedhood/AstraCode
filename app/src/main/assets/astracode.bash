# Offline catalog of Termux executables shipped in the signed APK.
_astra_offline() {
    local PREFIX="$ASTRA_CORE"
    local action=${1:-help} item file name
    shift || :
    case "$action" in
        list-all|list-installed|search)
            for file in "$PREFIX"/catalog/*; do
                name=${file##*/}
                [[ "$action" == list-installed && ! -x "$PREFIX/bin/$name" ]] && continue
                [[ "$action" == search && "$name" != *"$1"* ]] && continue
                printf '%s\n' "$name"
            done
            ;;
        install|reinstall|uninstall|remove)
            [[ $1 == -y ]] && shift
            (( $# )) || { echo "Specify a tool from pkg list-all" >&2; return 2; }
            for item in "$@"; do
                [[ "$item" =~ ^[a-zA-Z0-9][a-zA-Z0-9._+-]*$ && -f "$PREFIX/catalog/$item" ]] ||
                    { echo "Unavailable in this APK: $item" >&2; return 1; }
                if [[ $action == remove || $action == uninstall ]]; then
                    [[ $item != bash && $item != sh ]] || { echo "Shell required" >&2; return 1; }
                    /system/bin/rm -f "$PREFIX/bin/$item" || return 1
                else
                    /system/bin/ln -sf "$PREFIX/catalog/$item" "$PREFIX/bin/$item" || return 1
                    [[ -x "$PREFIX/bin/$item" ]] || return 1
                fi
                hash -r
            done
            ;;
        *) echo "Offline APK tools: pkg list-all | list-installed | search NAME | install NAME | uninstall NAME. Updates ship with AstraCode."
           [[ $action == help ]] ;;
    esac
}
# AstraCode's direct build environment is kept outside projects and their Git history.
_astra_project_env() {
    export ANDROID_HOME="$HOME/android-sdk" ANDROID_SDK_ROOT="$HOME/android-sdk"
    if [[ -d "$PREFIX/opt/android-sdk/platforms" && ! -d "$HOME/android-sdk/platforms" ]]; then
        export ANDROID_HOME="$PREFIX/opt/android-sdk" ANDROID_SDK_ROOT="$PREFIX/opt/android-sdk"
    fi
    export GRADLE_USER_HOME="$HOME/.gradle"
    if [[ -f "$HOME/.astra-jdk" ]]; then
        local selected=""
        IFS= read -r selected < "$HOME/.astra-jdk" || :
        if [[ $selected =~ ^(17|21)$ && -x "$PREFIX/lib/jvm/java-$selected-openjdk/bin/javac" ]]; then
            export JAVA_HOME="$PREFIX/lib/jvm/java-$selected-openjdk"
            export PATH="$JAVA_HOME/bin:$PATH"
        fi
    fi
    export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
}

# Direct distribution only. Keep the core shell usable if the network is offline.
_astra_activate() {
    export PREFIX=/data/data/com.astracode/tx/usr
    export PATH="$PREFIX/bin:$ASTRA_CORE/bin:/system/bin:/system/xbin"
    export LD_LIBRARY_PATH="$PREFIX/lib:$ASTRA_CORE/lib"
    export TMPDIR="$PREFIX/tmp" SHELL="$PREFIX/bin/bash" TERMUX_PREFIX="$PREFIX"
    export TERMUX_APP_PACKAGE_MANAGER=apt TERMUX_APP_PACKAGE_NAME=com.astracode
    export TERMUX_MAIN_PACKAGE_FORMAT=debian TERMUX_VERSION=0.118.3
    export DEBIAN_FRONTEND=noninteractive
    local j
    unset JAVA_HOME
    for j in 21 17 25; do
        if [[ -x $PREFIX/lib/jvm/java-$j-openjdk/bin/javac ]]; then
            export JAVA_HOME="$PREFIX/lib/jvm/java-$j-openjdk"
            export PATH="$JAVA_HOME/bin:$PATH"
            break
        fi
    done
    # Package operations reset PATH/JAVA_HOME while switching to the native
    # prefix. Reapply the saved JDK and SDK paths on every activation, even
    # when an APT operation later fails or is only a read-only lookup.
    _astra_project_env
    hash -r
}
_astra_bootstrap() (
    set -eo pipefail
    root=/data/data/com.astracode/tx
    if [[ -x $root/usr/bin/apt-get ]]; then exit 0; fi
    [[ -n $ASTRA_APK ]] || { echo 'Online packages require the direct release in the primary Android profile.' >&2; exit 1; }
    echo 'Preparing the signed package tools…'
    /system/bin/mkdir -p "$root"
    temp=$(/system/bin/mktemp -d "$root/install.XXXXXXXX")
    trap '/system/bin/rm -rf "$temp"' EXIT
    "$ASTRA_CORE/catalog/unzip" -p "$ASTRA_APK" "assets/shell/$ASTRA_ABI/usr.tgz" |
        "$ASTRA_CORE/catalog/gzip" -dc | "$ASTRA_CORE/catalog/tar" --no-same-owner -xf - -C "$temp"
    [[ -x $temp/bin/apt-get && -x $temp/bin/bash ]] || exit 1
    /system/bin/mkdir -p "$temp/tmp" "$temp/var/cache/apt/archives/partial" "$temp/var/lib/apt/lists/partial" "$temp/etc/apt/preferences.d" "$temp/etc/apt/sources.list.d" "$temp/var/log/apt"
    if [[ ! -e $root/home ]]; then /system/bin/ln -s "$HOME" "$root/home" || [[ -d $root/home ]]; fi
    printf 'deb https://packages.termux.dev/apt/termux-main stable main\n' > "$temp/etc/apt/sources.list"
    /system/bin/mv -T "$temp" "$root/usr" || [[ -x $root/usr/bin/apt-get ]]
)
# Refresh an authenticated index, with an alternate official Termux mirror only
# for the untouched AstraCode default source. Never override a custom repository or
# bypass signature validation. Test alternate sources from an inert, private file:
# interrupted/failed authentication never replaces the configured source.
_astra_signed_update() (
    local apt="$PREFIX/bin/apt-get" source="$PREFIX/etc/apt/sources.list" original original_bytes mirror temp=""
    local -a opts=(-o APT::Update::Error-Mode=any -o Acquire::Retries=2 -o Acquire::https::Timeout=30 -o Acquire::http::Timeout=30)
    rm -f -- "$PREFIX/var/lib/apt/astra-update" || return 1
    if "$apt" "${opts[@]}" "$@"; then
        date +%s > "$PREFIX/var/lib/apt/astra-update"
        return $?
    fi
    [[ $# == 1 && $1 == update && -f $source && ! -L $source ]] || return 1
    # Preserve trailing newlines when comparing the active source before publication.
    original_bytes=$(cat "$source" && printf '.') || return 1
    original=${original_bytes%.}
    while [[ $original == *$'\n' ]]; do original=${original%$'\n'}; done
    case "$original" in
        'deb https://packages.termux.dev/apt/termux-main stable main'|'deb https://packages-cf.termux.dev/apt/termux-main stable main'|'deb https://mirror.accum.se/mirror/termux.dev/termux-main stable main'|'deb https://mirror.mwt.me/termux/main stable main') ;;
        *) return 1 ;;
    esac
    # Never replace sources when the user or an additional repository configured
    # separate source files, including changes made during an alternate update.
    untouched_source() {
        [[ -f $source && ! -L $source && $(cat "$source" && printf '.') == "$original_bytes" ]] &&
            ! compgen -G "$PREFIX/etc/apt/sources.list.d/*.list" >/dev/null &&
            ! compgen -G "$PREFIX/etc/apt/sources.list.d/*.sources" >/dev/null
    }
    trap '[[ -z $temp ]] || rm -f -- "$temp"' EXIT
    for mirror in https://packages.termux.dev/apt/termux-main https://packages-cf.termux.dev/apt/termux-main https://mirror.accum.se/mirror/termux.dev/termux-main https://mirror.mwt.me/termux/main; do
        local next="deb $mirror stable main"
        [[ $next == "$original" ]] && continue
        untouched_source || return 1
        # This file lives outside sources.list.d and cannot become an active
        # repository on its own, even if the downloader is force-killed.
        temp=$(mktemp "$PREFIX/etc/apt/astra-source.XXXXXXXX") || return 1
        printf '%s\n' "$next" > "$temp" && chmod 0644 "$temp" || return 1
        printf 'Retrying authenticated Termux repository: %s\n' "$mirror" >&2
        if "$apt" "${opts[@]}" -o "Dir::Etc::sourcelist=$temp" -o Dir::Etc::sourceparts=- update; then
            untouched_source || return 1
            [[ -f $temp && ! -L $temp && $(cat "$temp" && printf '.') == "$next"$'\n.' ]] || return 1
            # Commit only the exact alternate that just passed authenticated
            # refresh. Do not turn a changed repository into a successful stamp.
            mv -fT -- "$temp" "$source" || return 1
            temp=""
            date +%s > "$PREFIX/var/lib/apt/astra-update"
            return $?
        fi
        rm -f -- "$temp" || return 1
        temp=""
    done
    return 1
)
_astra_apt() {
    _astra_bootstrap || return 1
    _astra_activate
    local rc=0
    if [[ $1 == install || $1 == reinstall || $1 == upgrade || $1 == search ]]; then
        if [[ ! -f $PREFIX/var/lib/apt/astra-update ]] || (( $(date +%s) - $(cat "$PREFIX/var/lib/apt/astra-update") > 21600 )); then
            _astra_apt update || return 1
        fi
    fi
    case "$1" in
        update)
            # Only successful authenticated refreshes count. A failed refresh cannot
            # mark stale lists as current or authorize cached installation.
            _astra_signed_update "$@" || return $? ;;
        search|show) "$PREFIX/bin/apt-cache" "$@" || rc=$? ;;
        list-installed) "$PREFIX/bin/dpkg-query" -W || rc=$? ;;
        list-all) "$PREFIX/bin/apt-cache" pkgnames || rc=$? ;;
        uninstall) shift; "$PREFIX/bin/apt-get" remove "$@" || rc=$? ;;
        *) "$PREFIX/bin/apt-get" "$@" || rc=$? ;;
    esac
    _astra_activate
    return "$rc"
}
if [[ -n $ASTRA_APK ]]; then
    apt() { _astra_apt "$@"; }
    apt-get() { _astra_apt "$@"; }
    if [[ -x /data/data/com.astracode/tx/usr/bin/apt-get ]]; then _astra_activate; fi
fi
pkg() {
    local action=${1:-help} item online=0
    shift || :
    case "$action" in
        install|reinstall|remove|uninstall)
            local args=()
            for item in "$@"; do
                case "$item" in
                    -y|--yes) ;;
                    jdk|java|jdk17|jdk-17) item=openjdk-17; online=1 ;;
                    jdk21|jdk-21) item=openjdk-21; online=1 ;;
                    *) [[ $item != */* && -f $ASTRA_CORE/catalog/$item ]] || online=1 ;;
                esac
                args+=("$item")
            done
            if (( online )); then
                if [[ ! -t 0 && $action == install ]]; then args=(-y "${args[@]}"); fi
                _astra_apt "$action" "${args[@]}"
            else
                _astra_offline "$action" "$@"
            fi ;;
        update|upgrade|show) _astra_apt "$action" "$@" ;;
        search) if [[ -n $ASTRA_APK ]]; then _astra_apt search "$@"; else _astra_offline search "$@"; fi ;;
        list-installed|list-all)
            _astra_offline "$action"
            if [[ -n $ASTRA_APK && -x $PREFIX/bin/apt-get ]]; then _astra_apt "$action"; fi ;;
        *) _astra_offline "$action" "$@" ;;
    esac
}

if [[ $- == *i* ]]; then
    PS1='AstraCode \w \$ '
    alias ll='ls -lah'
    alias project='cd "$PROJECT"'
    alias cls='clear'
    if [[ -n $ASTRA_APK ]]; then echo 'AstraCode • pkg install openjdk-17 • pkg search NAME'
    else echo 'AstraCode • pkg list-all for bundled tools • project to return'; fi
    [[ ! -f "$HOME/.bashrc" ]] || source "$HOME/.bashrc"
fi

_astra_project_env
astra_sdk() (
    set -e
    local cache="$HOME/.cache/astra-sdk" sdk="$HOME/android-sdk" staging
    mkdir -p "$cache" "$sdk/platforms" "$sdk/build-tools"
    staging=$(mktemp -d "$sdk/install.XXXXXXXX")
    trap 'rm -rf "$staging"' EXIT
    fetch_component() {
        local archive="$cache/$1.zip"
        if [[ ! -f "$archive" ]] || ! echo "$2  $archive" | sha256sum -c - >/dev/null 2>&1; then
            curl --proto '=https' --proto-redir '=https' -fSL --retry 3 -C - -o "$archive" "https://dl.google.com/android/repository/$1.zip" ||
                curl --proto '=https' --proto-redir '=https' -fSL --retry 2 -o "$archive" "https://dl.google.com/android/repository/$1.zip"
        fi
        echo "$2  $archive" | sha256sum -c - || { rm -f "$archive"; exit 1; }
        if [[ ! -e "$sdk/$4" ]]; then
            unzip -q "$archive" -d "$staging"
            mv "$staging/$3" "$sdk/$4"
        fi
    }
    fetch_component platform-36_r02 37607369a28c5b640b3a7998868d45898ebcb777565a0e85f9acf36f29631d2e android-36 platforms/android-36
    fetch_component build-tools_r36_linux 5d9ac77fb6ff43d9da518a337b4fcf8f9097113df531d99ccefe80ef7ce8250b android-16 build-tools/36.0.0
    test -f "$sdk/platforms/android-36/android.jar"
    test -f "$sdk/build-tools/36.0.0/lib/d8.jar"
    aapt2 version
)
