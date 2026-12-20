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
    # One traversal per package. Spawning grep for every header in a large
    # toolchain takes minutes on a phone. GNU grep -r skips symlinks.
    grep -ralFZ --exclude='*.jar' --exclude='*.apk' --exclude='*.zip' --exclude='*.gz' --exclude='*.dex' \
        "$old" "$dir" > "$stage/files" || [[ $? == 1 ]]
    xargs -0 -r sed -i 's@/data/data/com\.termux/files@/data/data/com.astracode/tx@g' < "$stage/files"
    find "$dir" -type l -print0 > "$stage/links"
    while IFS= read -r -d '' link; do
        target=$(readlink "$link")
        if [[ $target == "$old"/* ]]; then ln -sfn "$new${target#"$old"}" "$link"; fi
    done < "$stage/links"
    if [[ -f $dir/DEBIAN/md5sums ]]; then
        (cd "$dir" && find . -type f ! -path './DEBIAN/*' -printf '%P\0' | xargs -0 -r md5sum) > "$stage/sums"
        mv "$stage/sums" "$dir/DEBIAN/md5sums"
    fi
    # Some Termux archives store maintainer scripts as 0644. dpkg-deb
    # requires executable scripts on rebuild. Never follow links here.
    chmod 0755 "$dir/DEBIAN"
    for script in "$dir"/DEBIAN/{preinst,postinst,prerm,postrm,config}; do
        if [[ -f $script && ! -L $script ]]; then chmod 0755 "$script"; fi
    done
    dpkg-deb --root-owner-group -Zgzip -z1 -b "$dir" "$stage/out.deb" </dev/null >/dev/null
    mv -f "$stage/out.deb" "$deb"
    rm -rf "$dir"
done
