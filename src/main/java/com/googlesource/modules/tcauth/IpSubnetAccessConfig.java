/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

// Copyright (C) 2026 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.googlesource.modules.tcauth;

import com.google.common.flogger.FluentLogger;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.gerrit.server.config.SitePaths;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.nio.file.Path;
import org.eclipse.jgit.lib.Config;

@Singleton
final class IpSubnetAccessConfig {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  static final String PLUGIN_NAME = "access-ipsubnet";

  private final boolean failClosedOnMissingRemotePeer;
  private final boolean logDecisions;
  private final boolean failClosedOnGlobalPolicyError;
  private final Path globalPolicyPath;

  /**
   * Default enforcement mode for per-project policy. Applies only when a project does not set its
   * own {@code mode} in {@code refs/meta/config}. Does NOT affect the global CIDR list in {@code
   * etc/access-ipsubnet.config} — that list always enforces regardless of this setting.
   */
  private final IpSubnetPolicyEvaluator.Mode globalMode;

  @Inject
  IpSubnetAccessConfig(@GerritServerConfig Config cfg, SitePaths sitePaths) {
    this.failClosedOnMissingRemotePeer =
        cfg.getBoolean("plugin", PLUGIN_NAME, "failClosedOnMissingRemotePeer", false);
    this.logDecisions = cfg.getBoolean("plugin", PLUGIN_NAME, "logDecisions", false);
    this.failClosedOnGlobalPolicyError =
        cfg.getBoolean("plugin", PLUGIN_NAME, "failClosedOnGlobalPolicyError", true);
    this.globalPolicyPath = sitePaths.resolve("etc/" + PLUGIN_NAME + ".config");
    this.globalMode = IpSubnetPolicyEvaluator.Mode.ENFORCE;
  }

  private static IpSubnetPolicyEvaluator.Mode parseMode(String value) {
    if (value == null || value.trim().isEmpty()) {
      return IpSubnetPolicyEvaluator.Mode.ENFORCE;
    }
    try {
      return IpSubnetPolicyEvaluator.Mode.valueOf(value.trim().toUpperCase());
    } catch (IllegalArgumentException e) {
      logger.atWarning().log(
          "Unrecognized globalMode value '%s'; falling back to ENFORCE", value.trim());
      return IpSubnetPolicyEvaluator.Mode.ENFORCE;
    }
  }

  boolean failClosedOnMissingRemotePeer() {
    return failClosedOnMissingRemotePeer;
  }

  boolean logDecisions() {
    return logDecisions;
  }

  boolean failClosedOnGlobalPolicyError() {
    return failClosedOnGlobalPolicyError;
  }

  Path globalPolicyPath() {
    return globalPolicyPath;
  }

  IpSubnetPolicyEvaluator.Mode globalMode() {
    return globalMode;
  }
}
