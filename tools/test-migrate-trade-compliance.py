#!/usr/bin/env python3
# Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
# SPDX-License-Identifier: Apache-2.0

import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("migrate-trade-compliance.py")


def get(path, key):
    result = subprocess.check_output(
        ["git", "config", "--file", str(path), "--null", "--get-all", key]
    )
    return result[:-1].split(b"\0")


class MigrationTest(unittest.TestCase):
    def test_copies_all_exact_rule_values_and_preserves_other_entries(self):
        with tempfile.TemporaryDirectory() as directory:
            config = Path(directory) / "project.config"
            config.write_text(
                '[capability]\n'
                '\ttradeCompliance = group Compliance Team\n'
                '\ttradeCompliance = deny group Restricted Users\n'
                '\ttradeCompliance = exclusive group Another Team\n'
                '\tadministrateServer = group Admins\n'
            )
            before = get(config, "capability.tradeCompliance")
            subprocess.run(["python3", SCRIPT, config], check=True, capture_output=True)
            self.assertEqual(get(config, "capability.tcauth-tradeCompliance"), before)
            self.assertEqual(get(config, "capability.tradeCompliance"), before)
            self.assertEqual(get(config, "capability.administrateServer"), [b"group Admins"])
            after = config.read_bytes()
            self.assertNotEqual(subprocess.run(["python3", SCRIPT, config], capture_output=True).returncode, 0)
            self.assertEqual(config.read_bytes(), after)

    def test_no_legacy_rules_leaves_file_unchanged(self):
        with tempfile.TemporaryDirectory() as directory:
            config = Path(directory) / "project.config"
            config.write_text("[capability]\n administrateServer = group Admins\n")
            before = config.read_bytes()
            self.assertNotEqual(subprocess.run(["python3", SCRIPT, config], capture_output=True).returncode, 0)
            self.assertEqual(config.read_bytes(), before)


if __name__ == "__main__":
    unittest.main()
