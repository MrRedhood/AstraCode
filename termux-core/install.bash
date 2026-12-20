#!/data/data/com.astracode/tx/usr/bin/bash
# apt provides authenticated archives on stdin. Repack in a private staging
# directory so dpkg itself remains responsible for dependencies and upgrades.
set -euo pipefail
umask 022
export LC_ALL=C
old=/data/data/com.termux/files
new=/data/data/com.astracode/tx
stage=$(mktemp -d "$new/usr/tmp/astra.XXXXXXXX")
trap 'rm -rf -- "$stage"' EXIT
while IFS= read -r deb; do
    [[ -f $deb && ! -L $deb && $deb == "$new"/usr/var/cache/apt/archives/*.deb ]] || {
        echo "Use signed repository packages with pkg install" >&2
        exit 1
    }
    dir=$stage/pkg
    dpkg-deb -R "$deb" "$dir" </dev/null
    if [[ -d "$dir$old" ]]; then
        mkdir -p "$dir/data/data/com.astracode"
        mv "$dir$old" "$dir$new"
        rmdir "$dir/data/data/com.termux"
    fi
    find "$dir" -type f ! -name '*.jar' ! -name '*.apk' ! -name '*.zip' ! -name '*.gz' ! -name '*.dex' -print0 > "$stage/files"
    while IFS= read -r -d '' file; do
        if grep -aFq "$old" "$file"; then
            sed -i 's@/data/data/com\.termux/files@/data/data/com.astracode/tx@g' "$file"
        fi
    done < "$stage/files"
    find "$dir" -type l -print0 > "$stage/links"
    while IFS= read -r -d '' link; do
        target=$(readlink "$link")
        if [[ $target == "$old"/* ]]; then ln -sfn "$new${target#"$old"}" "$link"; fi
    done < "$stage/links"
    if [[ -f $dir/DEBIAN/md5sums ]]; then
        (cd "$dir" && find . -type f ! -path './DEBIAN/*' -printf '%P\0' | xargs -0 -r md5sum) > "$stage/sums"
        mv "$stage/sums" "$dir/DEBIAN/md5sums"
    fi
    dpkg-deb --root-owner-group -Zgzip -z1 -b "$dir" "$stage/out.deb" </dev/null >/dev/null
    mv -f "$stage/out.deb" "$deb"
    rm -rf "$dir"
done
