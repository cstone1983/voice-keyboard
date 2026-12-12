"""Voice Keyboard tap log: the server side.

Stores the gzipped JSON Lines batches the phone uploads (see docs/tap-log.md), one folder per person,
and answers with what it stored so the phone deletes a batch only once the server has every byte.
Nothing here deletes anything by itself: batches stay until the person deletes them.

Meant to be called from the learning service's request handler (learn.py):

    POST   vk/taplog?name=<file>   body: the gzip  -> store_batch(root, user, name, body)
    GET    vk/taplog                               -> status(root, user)
    DELETE vk/taplog                               -> delete_all(root, user)

and delete_all() from the forget-everything route too. `root` is e.g. /data/taplog.
"""

import gzip
import hashlib
import io
import json
import os
import re
import tempfile

NAME_RE = re.compile(r"^\d{10,16}-\d{3}\.jsonl\.gz$")
# A batch is at most 48K characters before gzip; anything far past that is not from the keyboard.
MAX_BODY = 8 * 1024 * 1024
MAX_UNZIPPED = 32 * 1024 * 1024


class BadBatch(ValueError):
    """The upload is not a tap log batch; answer 400."""


def user_dir(root, user):
    safe = re.sub(r"[^A-Za-z0-9_.@-]", "_", user or "")
    if not safe or safe.strip(".") == "":
        raise BadBatch("no user")
    return os.path.join(root, safe)


def _check_gzip(body):
    """The body must unzip to UTF-8 JSON lines, each an object with a kind and a time."""
    try:
        with gzip.GzipFile(fileobj=io.BytesIO(body)) as gz:
            raw = gz.read(MAX_UNZIPPED + 1)
    except (OSError, EOFError) as e:
        raise BadBatch("not gzip") from e
    if len(raw) > MAX_UNZIPPED:
        raise BadBatch("too large")
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError as e:
        raise BadBatch("not utf-8") from e
    lines = 0
    for line in text.splitlines():
        if not line.strip():
            continue
        try:
            obj = json.loads(line)
        except ValueError as e:
            raise BadBatch("not json lines") from e
        if not isinstance(obj, dict) or "e" not in obj or "t" not in obj:
            raise BadBatch("not a tap log line")
        lines += 1
    return lines


def store_batch(root, user, name, body):
    if not name or not NAME_RE.match(name):
        raise BadBatch("bad name")
    if not body or len(body) > MAX_BODY:
        raise BadBatch("bad size")
    lines = _check_gzip(body)
    sha = hashlib.sha256(body).hexdigest()
    folder = user_dir(root, user)
    os.makedirs(folder, exist_ok=True)
    path = os.path.join(folder, name)
    # The phone retries a batch whose answer it never got: the same file again is fine, and kept once.
    if os.path.exists(path):
        with open(path, "rb") as f:
            if hashlib.sha256(f.read()).hexdigest() == sha:
                return {"ok": True, "bytes": len(body), "sha256": sha, "name": name, "lines": lines, "dup": True}
        base, ext = name[: -len(".jsonl.gz")], ".jsonl.gz"
        n = 1
        while os.path.exists(os.path.join(folder, f"{base}.{n}{ext}")):
            n += 1
        path = os.path.join(folder, f"{base}.{n}{ext}")
    fd, tmp = tempfile.mkstemp(dir=folder, suffix=".part")
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(body)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    except BaseException:
        try:
            os.unlink(tmp)
        except OSError:
            pass
        raise
    return {"ok": True, "bytes": len(body), "sha256": sha, "name": os.path.basename(path), "lines": lines}


def _batches(folder):
    try:
        names = os.listdir(folder)
    except FileNotFoundError:
        return []
    return sorted(n for n in names if n.endswith(".jsonl.gz"))


def status(root, user):
    folder = user_dir(root, user)
    names = _batches(folder)
    total = sum(os.path.getsize(os.path.join(folder, n)) for n in names)
    first = int(names[0].split("-")[0]) if names else None
    last = int(names[-1].split("-")[0]) if names else None
    return {"ok": True, "files": len(names), "bytes": total, "first_ms": first, "last_ms": last}


def delete_all(root, user):
    folder = user_dir(root, user)
    n = 0
    for name in os.listdir(folder) if os.path.isdir(folder) else []:
        try:
            os.unlink(os.path.join(folder, name))
            n += 1
        except OSError:
            pass
    try:
        os.rmdir(folder)
    except OSError:
        pass
    return {"ok": True, "deleted": n}
