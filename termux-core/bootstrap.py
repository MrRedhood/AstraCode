"""Package signed-APK executables from Termux's pinned Android 7+ bootstrap.
Only APK-owned native files are executable. No downloaded code runs at startup.
"""
import tarfile, io, hashlib, os, re, shutil, subprocess, sys, tempfile, zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

VERSION = "2026.02.12-r1%2Bapt.android-7"
# Checksums from termux/termux-app app/build.gradle
ARCHES = [
    ("arm64-v8a", "aarch64", "ea2aeba8819e517db711f8c32369e89e7c52cee73e07930ff91185e1ab93f4f3"),
    ("armeabi-v7a", "arm", "a38f4d3b2f735f83be2bf54eff463e86dc32a3e2f9f861c1557c4378d249c018"),
    ("x86", "i686", "f5bc0b025b9f3b420b5fcaeefc064f888f5f22a0d6fd7090f4aac0c33eb3555b"),
    ("x86_64", "x86_64", "b7fd0f2e3a4de534be3144f9f91acc768630fc463eaf134ab2e64c545e834f7a"),
]
TOOLS = set("""bash curl grep sed gawk awk tar gzip gunzip xz bzip2 diff cmp patch
find xargs nano less more file which tree zip unzip clear tput strings lsof
coreutils cat chmod cp cut date dirname du echo env head id ls mkdir mv nproc
pwd realpath rm rmdir sha256sum sort tail touch tr uname uniq wc whoami
basename base64 sha1sum sha512sum md5sum comm dirname df expr ln printf
readlink split stat sync tee test timeout true false sleep seq yes paste rev""".split())

OLD=b"/data/data/com.termux/files"
NEW=b"/data/data/com.astracode/tx"
assert len(OLD)==len(NEW)

def developer_archive(z, dest):
    """Keep executable modes and symlinks in the authenticated Termux bootstrap."""
    with tarfile.open(dest, "w:gz", compresslevel=5) as tar:
        for name in z.namelist():
            if name.endswith("/") or name=="SYMLINKS.txt":
                continue
            assert not name.startswith("/") and ".." not in Path(name).parts
            data = z.read(name)
            if not data.startswith((b"PK", b"\x1f\x8b", b"dex\n")):
                data = data.replace(OLD, NEW)
            if name.endswith(".list") and name.startswith("var/lib/dpkg/info/"):
                data=data.replace(b"/data/data/com.termux/\n", b"/data/data/com.astracode/\n")
            info=tarfile.TarInfo(name)
            info.size=len(data)
            info.mode=0o755 if name.startswith(("bin/","libexec/","lib/")) or data.startswith(b"#!") else 0o644
            tar.addfile(info,io.BytesIO(data))
        for line in z.read("SYMLINKS.txt").decode().splitlines():
            if not line: continue
            target,name=line.strip().split("←")
            name=name.strip().lstrip("./")
            assert ".." not in Path(name).parts
            info=tarfile.TarInfo(name)
            info.type=tarfile.SYMTYPE
            info.linkname=target.strip().replace(OLD.decode(),NEW.decode())
            tar.addfile(info)
        for name,data in [
            ("etc/apt/apt.conf.d/99astracode", b'DPkg::Pre-Install-Pkgs { "/data/data/com.astracode/tx/usr/libexec/astra-install"; };\nDir::Cache "/data/data/com.astracode/tx/usr/var/cache/apt";\nDir::Cache::archives "/data/data/com.astracode/tx/usr/var/cache/apt/archives";\nAPT::Install-Recommends "false";\nDPkg::Options { "--force-confdef"; "--force-confold"; };\nAcquire::Retries "2";\n'),
            ("libexec/astra-install", Path(__file__).with_name("install.bash").read_bytes()),
        ]:
            info=tarfile.TarInfo(name)
            info.size=len(data)
            info.mode=0o755
            tar.addfile(info,io.BytesIO(data))

def bundle(args):
    abi, arch, checksum = args
    native = out / "libs" / abi
    native.mkdir(parents=True)
    path = cache / (checksum + ".zip")
    if not path.exists() or hashlib.sha256(path.read_bytes()).hexdigest() != checksum:
        if offline:
            raise RuntimeError("Cache the Termux bootstrap with an online build first")
        url = f"https://github.com/termux/termux-packages/releases/download/bootstrap-{VERSION}/bootstrap-{arch}.zip"
        temp = out / (arch + ".zip")
        subprocess.run(["curl", "-fsSL", "--retry", "3", "-o", str(temp), url], check=True)
        if hashlib.sha256(temp.read_bytes()).hexdigest() != checksum:
            raise ValueError("Bad Termux checksum for " + arch)
        temp.replace(path)
    links = {}
    assets = out / "assets" / "shell" / abi
    assets.mkdir(parents=True)
    with zipfile.ZipFile(path) as z:
        if developer:
            developer_archive(z, assets/"usr.tgz")
        names = {}
        for name in sorted(z.namelist()):
            part = Path(name)
            if name.startswith("share/doc/") and part.name.lower().startswith(("copyright","license","copying")):
                if ".." not in part.parts:
                    (assets / part).parent.mkdir(parents=True, exist_ok=True)
                    (assets / part).write_bytes(z.read(name))
            if name.endswith("/xterm-256color") or name.endswith("/cert.pem"):
                (assets / part.name).write_bytes(z.read(name))
            if not (name in {"bin/"+t for t in TOOLS} or (str(part.parent)=="lib" and ".so" in part.name)):
                continue
            data = z.read(name)
            if not data.startswith(b"\x7fELF"):
                continue
            key = hashlib.sha256(data).hexdigest()
            so = names.setdefault(key, "libastra_" + arch + "_" + str(len(names)) + ".so")
            (native / so).write_bytes(data)
            links[name] = so
        # Android's loader looks up the DT_NEEDED name, which may be a shorter
        # version of the real file. Build links from ELF metadata on every ABI.
        for name, so in list(links.items()):
            while name.startswith("lib/") and name.split(".")[-1].isdigit():
                name = name.rsplit(".", 1)[0]
                links.setdefault(name,so)
        required = {p: v for p,v in links.items() if p.startswith("bin/")}
        queue = list(required.values())
        system = {"libdl.so","liblog.so","libc.so","libandroid.so","libm.so","libz.so"}
        while queue:
            so = queue.pop()
            info = subprocess.check_output(["readelf","-d",str(native / so)], text=True, env=dict(os.environ, LC_ALL="C"))
            for dep in re.findall(r"\(NEEDED\).*?\[(.*?)\]",info):
                key = "lib/" + dep
                if dep in system or key in required:
                    continue
                if key not in links:
                    raise RuntimeError(f"Missing {abi} dependency {dep} for {so}")
                required[key] = links[key]
                queue.append(links[key])
        links = required
        for binary in native.iterdir():
            if binary.name not in links.values():
                binary.unlink()
        links["bin/awk"] = links["bin/gawk"]
        if "bin/bash" not in links:
            raise RuntimeError("Missing Termux bash: " + arch)
        links["bin/sh"] = links["bin/bash"]
        (assets / "index").write_text("".join(f"{name} {so}\n" for name,so in sorted(links.items())))
        print("Termux", arch, sorted(x for x in links if x.startswith("bin/")), flush=True)

if __name__ == "__main__":
    cache = Path(sys.argv[1])
    offline = sys.argv[2] == "true"
    cache.mkdir(parents=True,exist_ok=True)
    developer = sys.argv[3]=="true"
    dest = cache / sys.argv[4]
    if not dest.exists():
        out = Path(tempfile.mkdtemp(dir=cache))
        try:
            with ThreadPoolExecutor(4) as pool:
                list(pool.map(bundle, ARCHES))
            if not dest.exists():
                out.rename(dest)
        finally:
            if out.exists():
                shutil.rmtree(out)
