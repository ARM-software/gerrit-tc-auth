# Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
# SPDX-License-Identifier: Apache-2.0

load("@com_googlesource_gerrit_bazlets//:gerrit_plugin.bzl", "gerrit_plugin", "gerrit_plugin_tests")

gerrit_plugin(
    name = "tcauth",
    srcs = glob(["src/main/java/**/*.java"]),
    manifest_entries = [
        "Implementation-Title: Gerrit trade compliance permission module",
    ],
    provided_deps = ["@external_deps//:aopalliance_aopalliance"],
    resources = glob(["src/main/resources/**/*"]),
)

gerrit_plugin_tests(
    name = "tcauth_tests",
    size = "small",
    srcs = glob(["src/test/java/**/*.java"]),
    deps = [
        ":tcauth__plugin",
        "@external_deps//:aopalliance_aopalliance",
    ],
)
