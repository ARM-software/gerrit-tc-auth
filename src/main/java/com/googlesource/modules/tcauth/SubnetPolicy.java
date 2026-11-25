/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.common.collect.Multimap;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.ConfigUpdatedEvent;
import com.google.gerrit.server.config.GerritConfigListener;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import org.eclipse.jgit.lib.Config;

/** Independent opt-in compatibility policy. */
@Singleton
final class SubnetPolicy implements GerritConfigListener {
  private final boolean enabled;
  private final Provider<GlobalIpPolicyProvider> global;
  private final Provider<ProjectIpPolicyProvider> projects;
  private final RepositoryOriginAccess origin;
  private final boolean batch;

  @Inject
  SubnetPolicy(
      @GerritServerConfig Config config,
      Provider<GlobalIpPolicyProvider> global,
      Provider<ProjectIpPolicyProvider> projects,
      RepositoryOriginAccess origin,
      @Named("tcAuthBatch") boolean batch) {
    enabled = config.getBoolean("tradeCompliance", null, "enableSubnetPolicy", false);
    this.global = global;
    this.projects = projects;
    this.origin = origin;
    this.batch = batch;
    if (enabled) global.get();
  }

  boolean allows(Project.NameKey project) {
    if (!enabled || batch || OriginContext.current().isInternal()) return true;
    var address = origin.address();
    if (address.isEmpty()) return false;
    var site = global.get().get();
    if (!site.valid()) return false;
    return IpSubnetPolicyEvaluator.evaluate(
            address.get(), site.effectivePolicy(project), projects.get().get(project))
        .allow();
  }

  @Override
  public Multimap<ConfigUpdatedEvent.UpdateResult, ConfigUpdatedEvent.ConfigUpdateEntry>
      configUpdated(ConfigUpdatedEvent event) {
    return enabled ? global.get().configUpdated(event) : ConfigUpdatedEvent.NO_UPDATES;
  }
}
