# Offline catalog of Termux executables shipped in the signed APK.
pkg() {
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
if [[ $- == *i* ]]; then
    PS1='AstraCode \w \$ '
    alias ll='ls -lah'
    alias project='cd "$PROJECT"'
    alias cls='clear'
    echo 'Termux Bash • pkg list-all for bundled tools • project to return'
    [[ ! -f "$HOME/.bashrc" ]] || source "$HOME/.bashrc"
fi
