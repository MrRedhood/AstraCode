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
_astra_apt() {
    _astra_bootstrap || return 1
    _astra_activate
    local rc=0
    if [[ $1 == install || $1 == reinstall || $1 == upgrade || $1 == search ]]; then
        if [[ ! -f $PREFIX/var/lib/apt/astra-update ]] || (( $(date +%s) - $(cat "$PREFIX/var/lib/apt/astra-update") > 21600 )); then
            "$PREFIX/bin/apt-get" -o APT::Update::Error-Mode=any update || return 1
            date +%s > "$PREFIX/var/lib/apt/astra-update"
        fi
    fi
    case "$1" in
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
