"""Newest file mtime under each root.

Directory names in skip are not entered. Symlinks are not followed.
The request on stdin is {"skip": [...], "roots": [...]}.
Stdout is a JSON array of epoch milliseconds, one per root.
"""
import json
import os
import sys
from concurrent.futures import ThreadPoolExecutor


def newest(root, skip):
    best = 0
    stack = [root]
    while stack:
        current = stack.pop()
        try:
            iterator = os.scandir(current)
        except OSError:
            continue
        with iterator as entries:
            for entry in entries:
                try:
                    if entry.is_symlink():
                        continue
                    if entry.is_dir(follow_symlinks=False):
                        if entry.name not in skip:
                            stack.append(entry.path)
                        continue
                    if not entry.is_file(follow_symlinks=False):
                        continue
                    mtime_ms = entry.stat(follow_symlinks=False).st_mtime_ns // 1_000_000
                    if mtime_ms > best:
                        best = mtime_ms
                except OSError:
                    continue
    return best


def main():
    request = json.load(sys.stdin)
    skip = set(request.get("skip") or [])
    roots = list(request.get("roots") or [])
    if not roots:
        json.dump([], sys.stdout)
        return
    workers = min(8, len(roots))
    with ThreadPoolExecutor(max_workers=workers) as pool:
        values = list(pool.map(lambda root: newest(root, skip), roots))
    json.dump(values, sys.stdout)


if __name__ == "__main__":
    main()
