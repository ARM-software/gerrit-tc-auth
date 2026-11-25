#!/usr/bin/env python3
# Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
# SPDX-License-Identifier: Apache-2.0

"""Copy legacy Trade Compliance grants in an extracted All-Projects project.config."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

LEGACY = "capability.tradeCompliance"
NAMESPACED = "capability.tcauth-tradeCompliance"


def values(path, key):
    result = subprocess.run(
        ["git", "config", "--file", str(path), "--null", "--get-all", key],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )
    if result.returncode == 1:
        return []
    if result.returncode:
        raise RuntimeError(result.stderr.decode("utf-8", errors="replace").strip())
    return [value.decode("utf-8") for value in result.stdout[:-1].split(b"\0")]


def migrate(path):
    path = Path(path)
    if path.is_symlink() or not path.is_file():
        raise ValueError("project.config must be an existing regular file, not a symlink")
    legacy = values(path, LEGACY)
    if not legacy:
        raise ValueError("no legacy tradeCompliance rules found")
    if values(path, NAMESPACED):
        raise ValueError("namespaced capability already exists; reconcile it manually")

    fd, temporary = tempfile.mkstemp(prefix=".tc-migration-", dir=path.parent)
    os.close(fd)
    try:
        shutil.copy2(path, temporary)
        for value in legacy:
            subprocess.run(
                ["git", "config", "--file", temporary, "--add", NAMESPACED, value],
                check=True,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
            )
        if values(temporary, LEGACY) != legacy or values(temporary, NAMESPACED) != legacy:
            raise RuntimeError("grant verification failed")
        os.replace(temporary, path)
    finally:
        if os.path.exists(temporary):
            os.unlink(temporary)
    return len(legacy)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("project_config", help="extracted All-Projects project.config")
    args = parser.parse_args()
    try:
        count = migrate(args.project_config)
    except (OSError, UnicodeError, ValueError, RuntimeError, subprocess.CalledProcessError) as error:
        print(f"Migration failed: {error}", file=sys.stderr)
        return 1
    print(f"Copied {count} legacy rule(s); legacy rules remain in place. Review the diff before committing.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
