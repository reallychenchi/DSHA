import hashlib
import os
from pathlib import Path
import re
import resource
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

MAX_ARCHIVE = 8 * 1024 * 1024
MAX_MEMBER = 4 * 1024 * 1024
MAX_TOTAL = 16 * 1024 * 1024
MAX_FILES = 128
HEX = re.compile(r"[a-f0-9]{40}")
KEY = re.compile(r"[A-Za-z0-9_.-]{1,100}")
GIT = ("/usr/bin/git", "-c", "protocol.allow=never", "-c", "protocol.https.allow=always",
       "-c", "http.followRedirects=false", "-c", "credential.helper=", "-c", "core.hooksPath=/dev/null")


class ImportErrorCode(Exception):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def git(work, deadline, *args, limit=256 * 1024):
    env = {"HOME": str(work), "PATH": "/usr/bin:/bin", "LANG": "C.UTF-8",
           "GIT_CONFIG_NOSYSTEM": "1", "GIT_CONFIG_GLOBAL": "/dev/null",
           "GIT_TERMINAL_PROMPT": "0", "GIT_ASKPASS": "/bin/false"}
    with tempfile.TemporaryFile(dir=work) as out:
        result = subprocess.run((*GIT, *args), cwd=work, env=env, stdin=subprocess.DEVNULL,
                                stdout=out, stderr=subprocess.DEVNULL,
                                timeout=remaining(deadline, 30), check=False)
        if result.returncode != 0:
            raise ImportErrorCode("SKILL_GITHUB_GIT")
        out.seek(0)
        data = out.read(limit + 1)
        if len(data) > limit:
            raise ImportErrorCode("SKILL_GITHUB_SIZE")
        return data


def remaining(deadline, cap):
    seconds = deadline - time.monotonic()
    if seconds <= 0:
        raise ImportErrorCode("SKILL_GITHUB_TIMEOUT")
    return min(seconds, cap)


def valid_path(value):
    parts = value.split("/")
    return (len(value.encode("utf-8")) <= 512 and len(parts) <= 64
            and not any(c in value for c in "\\:\x00\n\r")
            and all(p.strip() and p not in (".", "..") and len(p.encode("utf-8")) <= 255 for p in parts))


def read_tree(rows, directory):
    prefix = directory + "/" if directory else ""
    files = {}
    for row in rows.split(b"\0")[:-1]:
        metadata, raw_path = row.split(b"\t", 1)
        mode, kind, oid = metadata.decode("ascii").split(" ")
        path = raw_path.decode("utf-8")
        if not path.startswith(prefix) or not valid_path(path):
            raise ImportErrorCode("SKILL_GITHUB_PATH")
        relative = path[len(prefix):]
        if kind != "blob" or mode not in ("100644", "100755") or not HEX.fullmatch(oid):
            raise ImportErrorCode("SKILL_GITHUB_ENTRY_TYPE")
        if relative in files or len(files) >= MAX_FILES:
            raise ImportErrorCode("SKILL_GITHUB_SIZE")
        files[relative] = (oid, mode)
    if "SKILL.md" not in files:
        raise ImportErrorCode("SKILL_GITHUB_DOCUMENT")
    return files


def read_raw(opener, url, deadline):
    data = bytearray()
    try:
        with opener.open(url, timeout=remaining(deadline, 8)) as response:
            while True:
                remaining(deadline, 8)
                part = response.read(8192)
                if not part:
                    return bytes(data)
                data.extend(part)
                if len(data) > MAX_MEMBER:
                    raise ImportErrorCode("SKILL_GITHUB_SIZE")
    except urllib.error.HTTPError as error:
        raise ImportErrorCode("SKILL_GITHUB_HTTP") from error


def create_zip(target, owner, repo, commit, directory, files, deadline, read):
    total = 0
    with zipfile.ZipFile(target, "x") as archive:
        for path, (oid, mode) in sorted(files.items()):
            full = directory + "/" + path if directory else path
            url = (f"https://raw.githubusercontent.com/{owner}/{repo}/{commit}/"
                   + urllib.parse.quote(full, safe="/"))
            data = read(url, deadline)
            total += len(data)
            if len(data) > MAX_MEMBER or total > MAX_TOTAL:
                raise ImportErrorCode("SKILL_GITHUB_SIZE")
            digest = hashlib.sha1(f"blob {len(data)}\0".encode("ascii") + data).hexdigest()
            if digest != oid:
                raise ImportErrorCode("SKILL_GITHUB_INTEGRITY")
            member = zipfile.ZipInfo(path)
            member.create_system = 3
            member.external_attr = (0o100755 if mode == "100755" else 0o100644) << 16
            archive.writestr(member, data, compress_type=zipfile.ZIP_DEFLATED)
            if target.stat().st_size > MAX_ARCHIVE:
                raise ImportErrorCode("SKILL_GITHUB_SIZE")
    if target.stat().st_size > MAX_ARCHIVE:
        raise ImportErrorCode("SKILL_GITHUB_SIZE")


def main():
    owner, repo, ref, directory = sys.argv[1:]
    if (not KEY.fullmatch(owner) or not KEY.fullmatch(repo) or owner in (".", "..")
            or repo in (".", "..") or (directory and not valid_path(directory))):
        raise ImportErrorCode("SKILL_GITHUB_INPUT")
    work = Path.cwd()
    deadline = time.monotonic() + 75
    resource.setrlimit(resource.RLIMIT_FSIZE, (32 * 1024 * 1024, 32 * 1024 * 1024))
    if ref != "HEAD" and not HEX.fullmatch(ref):
        if not ref.startswith(("refs/heads/", "refs/tags/")):
            raise ImportErrorCode("SKILL_GITHUB_INPUT")
        git(work, deadline, "check-ref-format", ref)
    bare = work / "source.git"
    git(work, deadline, "init", "--bare", "--template=", str(bare))
    git(work, deadline, "--git-dir", str(bare), "fetch", "--quiet", "--filter=blob:none",
        "--depth=1", "--no-tags", "--recurse-submodules=no", f"https://github.com/{owner}/{repo}.git", ref)
    commit = git(work, deadline, "--git-dir", str(bare), "rev-parse", "--verify",
                 "FETCH_HEAD^{commit}").decode("ascii").strip()
    if not HEX.fullmatch(commit) or (HEX.fullmatch(ref) and ref != commit):
        raise ImportErrorCode("SKILL_GITHUB_INTEGRITY")
    selection = (":(literal)" + directory,) if directory else ()
    tree = git(work, deadline, "--git-dir", str(bare), "ls-tree", "-rz", "--full-tree", commit, "--", *selection)
    files = read_tree(tree, directory)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    create_zip(work / "skill.zip", owner, repo, commit, directory, files, deadline,
               lambda url, end: read_raw(opener, url, end))
    print("APPFORGE_GITHUB_COMMIT " + commit)


if __name__ == "__main__":
    try:
        main()
    except ImportErrorCode as failure:
        print(str(failure))
    except (TimeoutError, subprocess.TimeoutExpired):
        print("SKILL_GITHUB_TIMEOUT")
    except (ValueError, OSError):
        print("SKILL_GITHUB_IO")
