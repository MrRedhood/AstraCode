"""Return one small UTF-8 file from a named code-server copy. Never run project code."""
import base64
import hashlib
import json
import os
import re
import stat
import sys
from pathlib import Path

LIMIT = 32 * 1024


def read_copy(project, path):
    parts = path.split("/")
    if not re.fullmatch(r"project-[a-z0-9_]{6,64}", project):
        raise ValueError("Unknown editor copy")
    if len(parts) > 100 or any(p in ("", ".", "..") or "\\" in p for p in parts):
        raise ValueError("Invalid file path")
    flags = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW
    directory = os.open(Path.home(), flags)
    try:
        for folder in ["AstraCode", project, *parts[:-1]]:
            child = os.open(folder, flags, dir_fd=directory)
            os.close(directory)
            directory = child
        fd = os.open(parts[-1], os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=directory)
        try:
            info = os.fstat(fd)
            if not stat.S_ISREG(info.st_mode) or info.st_nlink != 1 or info.st_size > LIMIT:
                raise ValueError("Select a regular text file up to 32 KiB")
            with os.fdopen(fd, "rb", closefd=False) as src:
                data = src.read(LIMIT + 1)
            if info.st_size != len(data) or info.st_mtime_ns != os.fstat(fd).st_mtime_ns:
                raise ValueError("File changed while reading. Try again.")
        finally:
            os.close(fd)
    finally:
        os.close(directory)
    data.decode("utf-8")
    if b"\x00" in data:
        raise ValueError("Binary file")
    return hashlib.sha256(data).hexdigest() + ":" + base64.b64encode(data).decode("ascii")


if __name__ == "__main__":
    try:
        project_name, relative = json.load(sys.stdin)
        print(read_copy(project_name, relative))
    except (OSError, UnicodeError):
        sys.exit("Open a UTF-8 file that still exists in the Termux copy.")
    except ValueError as error:
        sys.exit(str(error))
