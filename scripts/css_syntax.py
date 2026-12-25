"""Lightweight CSS structural checker (standard library only).

It is not a full CSS parser, but catches the failures that actually broke this project:
unbalanced braces/parens/brackets, stray characters such as `;)}`, and unterminated
comments/strings. Token skipping respects comments and quoted strings, so braces inside
`content:"}"` or data URLs do not create false positives.
"""
from __future__ import annotations

import sys
from pathlib import Path

OPENERS = {"{": "}", "(": ")", "[": "]"}
CLOSERS = {v: k for k, v in OPENERS.items()}


def css_errors(text: str):
    """Return a list of (line, message) structural errors for one CSS document."""
    errors = []
    stack = []
    line = 1
    i = 0
    length = len(text)
    while i < length:
        ch = text[i]
        if ch == "\n":
            line += 1
            i += 1
            continue
        if ch == "/" and i + 1 < length and text[i + 1] == "*":
            end = text.find("*/", i + 2)
            if end < 0:
                return errors + [(line, "unterminated comment")]
            line += text.count("\n", i, end + 2)
            i = end + 2
            continue
        if ch in ("'", '"'):
            quote = ch
            start_line = line
            i += 1
            closed = False
            while i < length:
                current = text[i]
                if current == "\\":
                    i += 2
                    continue
                if current == "\n":
                    line += 1
                if current == quote:
                    closed = True
                    i += 1
                    break
                i += 1
            if not closed:
                errors.append((start_line, "unterminated string"))
                break
            continue
        if ch in OPENERS:
            stack.append((ch, line))
            i += 1
            continue
        if ch in CLOSERS:
            if not stack:
                errors.append((line, f"unexpected '{ch}'"))
            elif stack[-1][0] != CLOSERS[ch]:
                opener, opened_at = stack[-1]
                errors.append((line, f"mismatched '{ch}' (opened '{opener}' at line {opened_at})"))
                stack.pop()
            else:
                stack.pop()
            i += 1
            continue
        i += 1
    for opener, opened_at in stack:
        errors.append((opened_at, f"unclosed '{opener}'"))
    return errors


def check_file(path: Path):
    try:
        text = path.read_text(encoding="utf-8-sig", errors="replace")
    except OSError as error:
        return [(0, f"cannot read file: {error}")]
    return css_errors(text)


def main(argv):
    if len(argv) < 2:
        print("usage: css_syntax.py FILE [FILE ...]", file=sys.stderr)
        return 2
    failed = False
    for raw in argv[1:]:
        path = Path(raw)
        errors = check_file(path)
        for line, message in errors:
            print(f"{path}:{line}: {message}")
            failed = True
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
