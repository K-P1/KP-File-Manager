# Path: desktop/src/kp_file_manager/smart_rename.py
# Purpose: Analyze filename boilerplate and execute reviewed, reversible file moves.
# Last changed: 2026-12-03, recognize technical media tags and preserve title spelling.
from collections import Counter
from dataclasses import dataclass
import json
import os
from pathlib import Path
import re
import shutil
import stat
import tempfile
import errno
import uuid

from .paths import RUNTIME_DIR

WORD = re.compile(r"[^\W_]+(?:['’][^\W_]+)*", re.UNICODE)
PROTECTED = set("a an the and or of in on to for with from by is it i you me my your we our love life night day time live remix mix version edit acoustic instrumental cover part chapter episode season vol volume feat ft featuring remastered deluxe track disc album song".split())
STOP_ONLY = set("a an the and or of in on to for with from by is it i you me my your we our".split())
# A codec alone or a bare number can be a genuine title. Require codec + bitrate.
CODEC_RATE = r"(?:mp3|mp4|m4a|aac|opus|ogg|flac|wav|webm|wma|mkv)[\s_-]+\d{2,4}\s*(?:k(?:bps)?|kb/s)"
NOISE = r"official\s+(?:(?:music|hd|hq|4k|\d{3,4}p)\s+)*(?:video|audio|lyrics?|visuali[sz]er)|lyrics?\s+video|(?:free\s+)?download|(?:high\s+quality|hq|hd|4k|\d{3,4}p|\d{2,3}\s?kbps)|(?:www\.)?[^\s]+\.(?:com|net|org|ng)|" + CODEC_RATE
CONTRACTION = re.compile(r"(?<![^\W_])(?:(?:don|can|won|isn|aren|wasn|weren|didn|doesn|haven|hasn|hadn|couldn|wouldn|shouldn|mustn|ain)_t|(?:i|you|he|she|it|we|they|that|what|who|there|here)_(?:m|s|re|ve|ll|d))(?![^\W_])", re.I)
POSSESSIVE = re.compile(r"(?<=[^\W\d_])_s(?=[\s_])")
BRACKET = re.compile(r"\(([^()]*)\)|\[([^\[\]]*)\]|\{([^{}]*)\}")
EDGE_NOISE = re.compile(r"(?:^|\s+[-|]\s+|\s+)(?:" + NOISE + r")\s*$", re.I)

SITE_PREFIX = re.compile(r"^\s*(?:https?://)?(?:www\.)?[\w.-]+\.(?:com|net|org|ng)\s*[-|_]\s*", re.I)
SITE_SUFFIX = re.compile(r"(?:\s+|[_|])(?:https?://)?(?:www\.)?[\w.-]+\.(?:com|net|org|ng)\s*$", re.I)

def suffix_of(name):
    return Path(name).suffix


def stem_of(name):
    suffix = suffix_of(name)
    return name[:-len(suffix)] if suffix else name


def normalized(stem):
    return re.sub(r"\s+", " ", re.sub(r"(?<=[^\W\d_])\.(?=[^\W\d_])|_+", " ", stem)).strip()


def phrases(text):
    words = [m.group().lower() for m in WORD.finditer(text)]
    return {tuple(words[i:i+n]) for n in range(1, 5) for i in range(len(words)-n+1)}


def clean(stem, recurring, extension=""):
    # Downloader suffixes are interpreted only immediately after a recognized codec block.
    original = stem
    brackets = list(BRACKET.finditer(stem))
    if brackets:
        last = brackets[-1]
        if re.fullmatch(CODEC_RATE, last.group()[1:-1].strip(), re.I):
            tail = stem[last.end():]
            if extension.lower() == ".lrc" and re.fullmatch(r"[_\s]+private\s*", tail, re.I):
                stem = stem[:last.end()]
            elif duplicate := re.fullmatch(r"_(\d+)\s*", tail):
                stem = f"{stem[:last.end()]} ({duplicate.group(1)})"
    stem = CONTRACTION.sub(lambda m: m.group().replace("_", "'"), stem)
    stem = POSSESSIVE.sub("'s", stem)
    def strip_bracket(match):
        inside = next(x for x in match.groups() if x is not None).strip()
        return " " if re.fullmatch(NOISE, inside, re.I) or re.fullmatch(NOISE, normalized(inside), re.I) else match.group()
    text = BRACKET.sub(strip_bracket, stem)
    text = normalized(SITE_SUFFIX.sub("", SITE_PREFIX.sub("", text)))
    while True:
        revised = EDGE_NOISE.sub("", text).strip(" -_|.")
        if revised == text or not WORD.search(revised):
            break
        text = revised
    # Repeated text is removable only at the edges, with another title word remaining.
    # Protected words, numeric identifiers, and bracketed version information survive.
    for _ in range(8):
        tokens = list(WORD.finditer(text))
        removed = False
        for n in range(min(4, len(tokens)-1), 0, -1):
            for leading in (True, False):
                group = tokens[:n] if leading else tokens[-n:]
                key = tuple(m.group().lower() for m in group)
                if key not in recurring or any(w in PROTECTED or any(c.isdigit() for c in w) for w in key):
                    continue
                start, end = group[0].start(), group[-1].end()
                edge = text[:start] if leading else text[end:]
                if edge.strip(" -_|.") or re.search(r"[()\[\]{}]", text[start:end]):
                    continue
                candidate = (text[end:] if leading else text[:start]).strip(" -_|.")
                if WORD.search(candidate) and any(m.group().lower() not in STOP_ONLY for m in WORD.finditer(candidate)):
                    text = candidate
                    removed = True
                    break
            if removed:
                break
        if not removed:
            break
    text = re.sub(r"\s+", " ", text).strip(" -_|.")
    text = re.sub(r"\s+([)\]}])", r"\1", text)
    text = re.sub(r"([(\[{])\s+", r"\1", text)
    if not WORD.search(text):
        return original
    return text


@dataclass(frozen=True)
class Rename:
    source: Path
    target: Path
    fingerprint: tuple


def fingerprint(path):
    s = path.lstat()
    if not stat.S_ISREG(s.st_mode):
        raise ValueError(f"Not a regular file: {path}")
    return (s.st_dev, s.st_ino, s.st_size, s.st_mtime_ns)


def analyze(source, destination="", extension="*", progress=lambda *_: None):
    source = Path(source).resolve(strict=True)
    dest = Path(destination).resolve(strict=True) if destination else source
    if not source.is_dir() or not dest.is_dir():
        raise ValueError("Select existing source and destination folders.")
    ext = extension.strip().lower().lstrip(".")
    files = sorted((p for p in source.iterdir() if p.is_file() and not p.is_symlink() and not p.name.startswith(".") and (ext in ("", "*") or p.suffix.lower() == "." + ext)), key=lambda p: (p.name.casefold(), p.name))
    counts = Counter()
    for i, p in enumerate(files, 1):
        counts.update(phrases(normalized(stem_of(p.name))))
        progress(i, 2*len(files), "Analyzing " + p.name)
    recurring = {key for key, count in counts.items() if count >= 2 and count*5 > len(files)}
    reserved = {p.name.casefold() for p in dest.iterdir()}
    plan = []
    for i, p in enumerate(files, 1):
        suffix = suffix_of(p.name)
        stem = clean(stem_of(p.name), recurring, suffix)
        name = stem + suffix
        # Avoid Windows reserved names and illegal generated characters.
        if re.match(r"(?i)^(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\.|$)", name) or re.search(r'[<>:"/\\|?*\x00-\x1f]', name):
            name = p.name
            stem = stem_of(name)
        if dest == source and name.casefold() == p.name.casefold():
            # Case-only renames are intentionally skipped on case-insensitive volumes.
            name = p.name
        if dest / name != p:
            k = 2
            while name.casefold() in reserved:
                name = f"{stem} ({k}){suffix}"
                k += 1
            reserved.add(name.casefold())
            plan.append(Rename(p, dest / name, fingerprint(p)))
        progress(len(files)+i, 2*len(files), "Planning " + p.name)
    flags = sorted(((" ".join(k), counts[k], len(files)) for k in recurring), key=lambda r: (-r[1], r[0]))
    return plan, flags, len(files)


def _write(path, records):
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=".smart-rename-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(records, f, ensure_ascii=False)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def _read(path):
    if not path.exists():
        return []
    with path.open(encoding="utf-8") as f:
        return json.load(f)


def _transfer(source, target, expected, record_target):
    if fingerprint(source) != tuple(expected):
        raise ValueError("Source changed since review")
    if any(p.name.casefold() == target.name.casefold() for p in target.parent.iterdir()):
        raise FileExistsError(str(target))
    # Exclusive target creation: never replace another file, even after preview.
    try:
        os.link(source, target)
    except OSError as e:
        if e.errno not in (errno.EXDEV, errno.EPERM, errno.EOPNOTSUPP, errno.ENOSYS, errno.EACCES):
            raise
        with source.open("rb") as src, target.open("xb") as out:
            try:
                shutil.copyfileobj(src, out)
                out.flush()
                os.fsync(out.fileno())
                shutil.copystat(source, target)
            except BaseException:
                target.unlink()
                raise
    # Journal before removing original. A failed unlink leaves both copies intact.
    target_id = fingerprint(target)
    record_target(target_id)
    if fingerprint(source) != tuple(expected):
        raise ValueError("Source changed during transfer; both paths retained")
    source.unlink()
    return target_id


class SmartRename:
    def __init__(self, journal=None):
        self.journal = Path(journal) if journal is not None else RUNTIME_DIR / "smart_rename_history.json"

    def apply(self, plan, progress=lambda *_: None):
        records = _read(self.journal)
        batch = uuid.uuid4().hex
        errors = []
        done = 0
        for i, item in enumerate(plan, 1):
            record = {"batch": batch, "source": str(item.source), "target": str(item.target), "source_id": item.fingerprint, "target_id": None}
            def save_target(identity):
                record["target_id"] = identity
                records.append(record)
                _write(self.journal, records)
            try:
                _transfer(item.source, item.target, item.fingerprint, save_target)
                done += 1
            except (OSError, ValueError) as e:
                errors.append(f"{item.source.name}: {e}")
            progress(i, len(plan), item.source.name)
        return done, errors

    def undo(self, progress=lambda *_: None):
        records = _read(self.journal)
        done = 0
        errors = []
        latest = [r for r in records if r.get("batch") == records[-1].get("batch")] if records else []
        total = len(latest)
        for i, record in enumerate(list(reversed(latest)), 1):
            source, target = Path(record["source"]), Path(record["target"])
            try:
                # Recovery for a completed restore whose final history update failed.
                if record.get("restored_id") and not target.exists() and fingerprint(source) == tuple(record["restored_id"]):
                    pass
                else:
                    def save_restore(identity):
                        record["restored_id"] = identity
                        _write(self.journal, records)
                    _transfer(target, source, record["target_id"], save_restore)
                records.remove(record)
                _write(self.journal, records)
                done += 1
            except (OSError, ValueError) as e:
                errors.append(f"{target.name}: {e}")
            progress(i, total, target.name)
        return done, errors
