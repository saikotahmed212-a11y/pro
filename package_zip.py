#!/usr/bin/env python3
"""Packages the AutoPilot v7 project cleanly into AutoPilot-v7-Fixed.zip."""

import os
import zipfile

EXCLUDE_DIRS = {
    ".git",
    ".gradle",
    "build",
    ".idea",
    "__pycache__",
    "captures",
    ".cxx",
}
EXCLUDE_FILES = {
    "local.properties",
    "AutoPilot-v7-Fixed.zip",
}

def main():
    root = os.path.abspath(os.path.dirname(__file__))
    out_path = os.path.join(root, "AutoPilot-v7-Fixed.zip")
    count = 0
    with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
        for dirpath, dirnames, filenames in os.walk(root):
            dirnames[:] = [d for d in dirnames if d not in EXCLUDE_DIRS]
            for name in filenames:
                if name in EXCLUDE_FILES or name.endswith(".apk") or name.endswith(".aab"):
                    continue
                full_path = os.path.join(dirpath, name)
                rel_path = os.path.relpath(full_path, root)
                zf.write(full_path, rel_path)
                count += 1
    print(f"Created {out_path} with {count} files.")

if __name__ == "__main__":
    main()
