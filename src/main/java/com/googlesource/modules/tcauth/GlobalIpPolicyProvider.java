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

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Multimap;
import com.google.common.flogger.FluentLogger;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.ConfigUpdatedEvent;
import com.google.gerrit.server.config.ConfigUpdatedEvent.ConfigUpdateEntry;
import com.google.gerrit.server.config.ConfigUpdatedEvent.UpdateResult;
import com.google.gerrit.server.config.GerritConfigListener;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.Config;

@Singleton
final class GlobalIpPolicyProvider implements GerritConfigListener {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  record GlobalPolicy(
      boolean valid,
      IpSubnetPolicyEvaluator.CompiledPolicy globalPolicy,
      ImmutableMap<String, IpSubnetPolicyEvaluator.CompiledPolicy> projectPolicies,
      Optional<String> errorMessage) {
    static GlobalPolicy empty() {
      return new GlobalPolicy(
          true, IpSubnetPolicyEvaluator.CompiledPolicy.EMPTY, ImmutableMap.of(), Optional.empty());
    }

    IpSubnetPolicyEvaluator.CompiledPolicy effectivePolicy(Project.NameKey project) {
      return globalPolicy.merge(
          projectPolicies.getOrDefault(
              project.get(), IpSubnetPolicyEvaluator.CompiledPolicy.EMPTY));
    }

    static GlobalPolicy invalid(String error) {
      return new GlobalPolicy(
          false,
          IpSubnetPolicyEvaluator.CompiledPolicy.EMPTY,
          ImmutableMap.of(),
          Optional.of(error));
    }
  }

  private final Path path;
  private volatile GlobalPolicy policy;

  @Inject
  GlobalIpPolicyProvider(IpSubnetAccessConfig config) {
    this.path = config.globalPolicyPath();
    this.policy = readPolicy(true);
    if (!policy.valid()) {
      logger.atSevere().log(
          "Failed to load global policy from %s: %s",
          path, policy.errorMessage().orElse("Unknown error"));
    }
  }

  GlobalPolicy get() {
    return policy;
  }

  @Override
  public synchronized Multimap<UpdateResult, ConfigUpdateEntry> configUpdated(
      ConfigUpdatedEvent event) {
    // The external policy file can change even when gerrit.config has not.
    GlobalPolicy loaded = readPolicy(false);
    if (loaded.valid()) {
      policy = loaded;
      logger.atInfo().log("Reloaded global policy from %s", path);
    } else {
      logger.atSevere().log(
          "Failed to reload global policy from %s; retaining current policy: %s",
          path, loaded.errorMessage().orElse("Unknown error"));
    }
    // This listener does not accept or reject any gerrit.config settings.
    return ConfigUpdatedEvent.NO_UPDATES;
  }

  private GlobalPolicy readPolicy(boolean startup) {
    try {
      return parseFile(Files.readString(path, StandardCharsets.UTF_8));
    } catch (NoSuchFileException e) {
      return startup
          ? GlobalPolicy.empty()
          : GlobalPolicy.invalid("Global policy file does not exist: " + path);
    } catch (IOException e) {
      return GlobalPolicy.invalid("Failed to read " + path + ": " + e.getMessage());
    }
  }

  private static GlobalPolicy parseFile(String text) {
    Config cfg = new Config();
    try {
      cfg.fromText(text);
    } catch (ConfigInvalidException e) {
      return GlobalPolicy.invalid("Invalid global policy config: " + e.getMessage());
    }

    try {
      for (String section : cfg.getSections()) {
        if (!section.equalsIgnoreCase("global") && !section.equalsIgnoreCase("project")) {
          throw new IllegalArgumentException("Unknown section: " + section);
        }
        if (section.equalsIgnoreCase("global") && !cfg.getSubsections(section).isEmpty()) {
          throw new IllegalArgumentException("Global section must not have a subsection");
        }
        if (section.equalsIgnoreCase("project") && !cfg.getNames(section).isEmpty()) {
          throw new IllegalArgumentException("Project section requires a name");
        }
      }
      checkKeys(cfg, "global", null);
      IpSubnetPolicyEvaluator.CompiledPolicy global =
          new IpSubnetPolicyEvaluator.CompiledPolicy(
              CidrMatcher.parseList(cfg.getStringList("global", null, "allowedSubnet")),
              CidrMatcher.parseList(cfg.getStringList("global", null, "blockedSubnet")));

      ImmutableMap.Builder<String, IpSubnetPolicyEvaluator.CompiledPolicy> projectPolicies =
          ImmutableMap.builder();
      for (String project : cfg.getSubsections("project")) {
        if (project.isEmpty()) throw new IllegalArgumentException("Empty project name");
        checkKeys(cfg, "project", project);
        projectPolicies.put(
            project,
            new IpSubnetPolicyEvaluator.CompiledPolicy(
                CidrMatcher.parseList(cfg.getStringList("project", project, "allowedSubnet")),
                CidrMatcher.parseList(cfg.getStringList("project", project, "blockedSubnet"))));
      }

      return new GlobalPolicy(true, global, projectPolicies.build(), Optional.empty());
    } catch (IllegalArgumentException e) {
      return GlobalPolicy.invalid("Invalid global CIDR policy: " + e.getMessage());
    }
  }

  private static void checkKeys(Config cfg, String section, String subsection) {
    Set<String> allowed = Set.of("allowedsubnet", "blockedsubnet");
    for (String name : cfg.getNames(section, subsection)) {
      if (!allowed.contains(name.toLowerCase(Locale.ROOT))) {
        throw new IllegalArgumentException("Unknown subnet key: " + name);
      }
    }
  }
}
