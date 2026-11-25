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

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.config.PluginConfigFactory;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CancellationException;

@Singleton
final class ProjectIpPolicyProvider {
  private final ProjectCache projectCache;
  private final PluginConfigFactory pluginConfigFactory;

  @Inject
  ProjectIpPolicyProvider(ProjectCache projectCache, PluginConfigFactory pluginConfigFactory) {
    this.projectCache = projectCache;
    this.pluginConfigFactory = pluginConfigFactory;
  }

  IpSubnetPolicyEvaluator.ProjectPolicy get(Project.NameKey projectName) {
    try {
      Optional<ProjectState> project = projectCache.get(projectName);
      if (project.isEmpty()) {
        return IpSubnetPolicyEvaluator.ProjectPolicy.invalid(
            IpSubnetPolicyEvaluator.Mode.ENFORCE, "Project not found");
      }

      PluginConfig cfg =
          pluginConfigFactory.getFromProjectConfigWithInheritance(
              project.get(), IpSubnetAccessConfig.PLUGIN_NAME);

      boolean enabled = cfg.getBoolean("enabled", false);
      if (!enabled) {
        return IpSubnetPolicyEvaluator.ProjectPolicy.DISABLED;
      }

      IpSubnetPolicyEvaluator.Mode mode = IpSubnetPolicyEvaluator.Mode.ENFORCE;
      String configuredMode = cfg.getString("mode", null);
      if (configuredMode != null && !configuredMode.trim().isEmpty()) {
        try {
          mode =
              IpSubnetPolicyEvaluator.Mode.valueOf(configuredMode.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
          return IpSubnetPolicyEvaluator.ProjectPolicy.invalid(
              IpSubnetPolicyEvaluator.Mode.ENFORCE,
              String.format("Invalid mode '%s'", configuredMode));
        }
      }

      try {
        return new IpSubnetPolicyEvaluator.ProjectPolicy(
            true,
            mode,
            new IpSubnetPolicyEvaluator.CompiledPolicy(
                CidrMatcher.parseList(cfg.getStringList("allowedSubnet")),
                CidrMatcher.parseList(cfg.getStringList("blockedSubnet"))),
            false,
            Optional.empty());
      } catch (IllegalArgumentException e) {
        return IpSubnetPolicyEvaluator.ProjectPolicy.invalid(mode, e.getMessage());
      }
    } catch (CancellationException e) {
      throw e;
    } catch (RuntimeException e) {
      return IpSubnetPolicyEvaluator.ProjectPolicy.invalid(
          IpSubnetPolicyEvaluator.Mode.ENFORCE, "Failed to load project policy: " + e.getMessage());
    }
  }
}
