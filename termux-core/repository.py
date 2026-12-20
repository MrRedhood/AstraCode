"""Authenticate Termux repository metadata with the bootstrap's pinned keyring."""
import gzip, bz2, hashlib, lzma, os, re, shutil, subprocess, tempfile, zipfile
from pathlib import Path

MIRRORS = [
    'https://packages.termux.dev/apt/termux-main',
    'https://mirror.accum.se/mirror/termux.dev/termux-main',
    'https://mirror.mwt.me/termux/main',
    'https://packages-cf.termux.dev/apt/termux-main',
]

def fetch(url, target, digest=None):
    if digest and target.exists() and hashlib.sha256(target.read_bytes()).hexdigest() == digest:
        return
    tmp = target.with_suffix('.download')
    subprocess.run(['curl','--proto','=https','-fLsS','--connect-timeout','8','--max-time','125','--retry','1','-o',str(tmp),url],check=True)
    if digest and hashlib.sha256(tmp.read_bytes()).hexdigest()!=digest:
        raise ValueError('SHA256 mismatch for '+url)
    tmp.replace(target)

def index(bootstrap, arch, root):
    keys = []
    with zipfile.ZipFile(bootstrap) as z:
        for file in z.namelist():
            if file.endswith('.gpg') and ('keyring' in file or 'trusted.gpg' in file):
                key=root/Path(file).name
                key.write_bytes(z.read(file))
                keys.extend(['--keyring',str(key.absolute())])
    if not keys:
        raise ValueError("Missing Termux trusted keyring")
    for mirror in MIRRORS:
        try:
            url = mirror+'/dists/stable'
            rel = root/'InRelease'
            fetch(url+'/InRelease',rel)
            subprocess.run(['gpgv',*keys,str(rel)],check=True)
            records={parts[2]:parts[0] for line in rel.read_text().splitlines()
                     if len(parts:=line.split())==3 and re.fullmatch('[a-f0-9]{64}',parts[0])}
            key='main/binary-'+arch+'/Packages'
            names=[key+ext for ext in ['.xz','.gz','.bz2',''] if key+ext in records]
            if not names:
                raise ValueError(str(list(records)[:15]))
            target=names[0]
            fetch(url+'/'+target,root/'Index',records[target])
            decode={'.xz':lzma.decompress,'.gz':gzip.decompress,'.bz2':bz2.decompress,'':lambda x:x}
            raw = decode[Path(target).suffix]((root/'Index').read_bytes()).decode()
            data=[dict(re.findall(r'^([\w-]+): (.*)$',entry,re.M)) for entry in raw.split('\n\n') if entry.startswith('Package: ')]
            return {item['Package']: item for item in data},mirror
        except Exception as exc:
            print(arch,mirror,str(exc),flush=True)
    raise RuntimeError('Cannot authenticate the Termux package index for '+arch)

def download(name, db, mirror, root):
    item=db[name]
    filename=item['Filename']
    if not re.fullmatch('[a-zA-Z0-9+._/~-]+',filename) or '..' in filename:
        raise ValueError(filename)
    output=root/(name+'.deb')
    for server in dict.fromkeys([mirror]+MIRRORS):
        try:
            fetch(server+'/'+filename,output,item['SHA256'])
            return output
        except (ValueError, subprocess.CalledProcessError):
            continue
    raise RuntimeError('Cannot retrieve verified '+name)

def audit(entry):
    abi,arch,checksum=entry
    with tempfile.TemporaryDirectory() as tmp:
        root=Path(tmp)
        bootstrap=root/'bootstrap.zip'
        fetch(f"https://github.com/termux/termux-packages/releases/download/bootstrap-{VERSION}/bootstrap-{arch}.zip",bootstrap,checksum)
        db,mirror=index(bootstrap,arch,root)
        for name in ('openjdk-17','openjdk-21','python','git','nodejs-lts','make','gradle'):
            info=db.get(name,{})
            print(arch,name,info.get('Version'),info.get('Size'),info.get('Depends'),flush=True)
        pkg=download('openjdk-17',db,mirror,root)
        subprocess.run(['dpkg-deb','-x',str(pkg),str(root/'pkg')],check=True)
        home=next((root/'pkg').rglob("java-17-openjdk"))
        print(arch,home,[(p.name,p.stat().st_size) for p in (home/'lib').iterdir() if p.stat().st_size>1000000])
        for f in [home/'bin/java', home/'lib/libjli.so',home/'lib/server/libjvm.so']:
            print(arch,f.name,subprocess.check_output(["readelf","-d",str(f)],text=True).split('RUNPATH')[0][:450])
        print(arch,'JAVA_HOME support', b'JAVA_HOME' in (home/'lib/libjli.so').read_bytes(),flush=True)
if __name__=='__main__':
    from bootstrap import ARCHES,VERSION
    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(4) as pool:
        list(pool.map(audit,ARCHES))
