#!/usr/bin/env python3
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CHECKED = ["src", "tools", "gradle", "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "version.properties", "proguard-rules.pro"]
SKIPPED_DIRS = {"build", "__pycache__", "wrapper"}
SLASH_LANGUAGES = {".kt", ".kts", ".java"}
MARKUP_LANGUAGES = {".xml"}
HASH_LANGUAGES = {".py", ".sh", ".toml", ".properties", ".pro"}
HASH_FILES = {"check"}
LICENCE_MARK = "SPDX-License-Identifier"
ALLOWED_HASH = re.compile(r"^#!")
MARKUP_COMMENT = re.compile(r"<!--.*?-->", re.DOTALL)


def slash_comment_spans(text):
    spans = []
    closers = []
    index = 0
    length = len(text)
    while index < length:
        closer = closers[-1] if closers else None
        if closer in ('"', '"""'):
            if text.startswith(closer, index):
                closers.pop()
                index += len(closer)
            elif closer == '"' and text[index] == "\\":
                index += 2
            elif text.startswith("${", index):
                closers.append("}")
                index += 2
            else:
                index += 1
            continue
        if text.startswith("//", index):
            end = text.find("\n", index)
            end = length if end < 0 else end
            spans.append((index, end))
            index = end
        elif text.startswith("/*", index):
            end = block_end(text, index)
            spans.append((index, end))
            index = end
        elif text.startswith('"""', index):
            closers.append('"""')
            index += 3
        elif text[index] == '"':
            closers.append('"')
            index += 1
        elif text[index] == "'":
            index = char_end(text, index)
        elif text[index] == "{" and closer is not None:
            closers.append("}")
            index += 1
        elif text[index] == "}" and closer == "}":
            closers.pop()
            index += 1
        else:
            index += 1
    return spans


def block_end(text, start):
    depth = 0
    index = start
    while index < len(text):
        if text.startswith("/*", index):
            depth += 1
            index += 2
        elif text.startswith("*/", index):
            depth -= 1
            index += 2
            if depth == 0:
                return index
        else:
            index += 1
    return len(text)


def char_end(text, start):
    index = start + 1
    while index < len(text) and text[index] not in "'\n":
        index += 2 if text[index] == "\\" else 1
    return index + 1


def markup_comment_spans(text):
    return [match.span() for match in MARKUP_COMMENT.finditer(text)]


def hash_comment_spans(text):
    spans = []
    offset = 0
    for line in text.splitlines(keepends=True):
        if line.lstrip().startswith("#") and not ALLOWED_HASH.match(line):
            spans.append((offset, offset + len(line.rstrip("\n"))))
        offset += len(line)
    return spans


def is_licence_header(text, span):
    start, end = span
    before = text[:start]
    leading = before.strip() == "" or re.fullmatch(r"\s*<\?xml[^>]*\?>\s*", before) is not None
    return leading and LICENCE_MARK in text[start:end]


def comment_spans(path, text):
    if path.suffix in SLASH_LANGUAGES:
        spans = slash_comment_spans(text)
    elif path.suffix in MARKUP_LANGUAGES:
        spans = markup_comment_spans(text)
    elif path.suffix in HASH_LANGUAGES or path.name in HASH_FILES:
        spans = hash_comment_spans(text)
    else:
        return []
    return [span for span in spans if not is_licence_header(text, span)]


def checked_files():
    for entry in CHECKED:
        top = ROOT / entry
        paths = sorted(top.rglob("*")) if top.is_dir() else [top]
        for path in paths:
            if path.is_file() and not SKIPPED_DIRS & set(path.relative_to(ROOT).parts):
                yield path


def main():
    found = 0
    for path in checked_files():
        text = path.read_text(errors="replace")
        for start, _ in comment_spans(path, text):
            found += 1
            number = text.count("\n", 0, start) + 1
            print(f"{path.relative_to(ROOT)}:{number}: {text.splitlines()[number - 1].strip()}")
    if found:
        print(f"{found} comments (only a file's licence header is allowed; see AGENTS.md)")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
