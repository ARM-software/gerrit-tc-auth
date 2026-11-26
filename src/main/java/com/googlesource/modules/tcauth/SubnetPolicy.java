/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.common.collect.Multimap;
import com.google.common.flogger.FluentLogger;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.config.ConfigUpdatedEvent;
import com.google.gerrit.server.config.GerritConfigListener;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import java.net.InetAddress;
import java.util.Optional;
import org.eclipse.jgit.lib.Config;

/** Independent opt-in compatibility policy. */
@Singleton
final class SubnetPolicy implements GerritConfigListener {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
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
    return allows(project, origin.address());
  }

  boolean allows(Project.NameKey project, Optional<InetAddress> address) {
    if (!enabled || batch || OriginContext.current().isInternal()) return true;
    if (address.isEmpty()) return false;
    var site = global.get().get();
    if (!site.valid()) return false;
    IpSubnetPolicyEvaluator.Evaluation evaluation =
        IpSubnetPolicyEvaluator.evaluate(
            address.get(), site.effectivePolicy(project), projects.get().get(project));
    reportDiagnostic(project, address.get(), evaluation);
    return evaluation.allow();
  }

  static void reportDiagnostic(
      Project.NameKey project,
      java.net.InetAddress address,
      IpSubnetPolicyEvaluator.Evaluation evaluation) {
    switch (evaluation.reason()) {
      case ALLOW_INVALID_PROJECT_POLICY_LOG_ONLY:
      case ALLOW_LOG_ONLY_PROJECT_BLOCK:
      case ALLOW_LOG_ONLY_PROJECT_ALLOW_MISS:
        if (OriginContext.firstDiagnostic(project.get() + "\0" + evaluation.reason())) {
          logger.atInfo().log(
              "subnet_policy=log_only project=%s client_ip=%s reason=%s rule=%s",
              GitAudit.safeField(project.get()),
              address.getHostAddress(),
              evaluation.reason(),
              evaluation.matchedRule().map(GitAudit::safeField).orElse("unavailable"));
        }
        break;
      default:
        break;
    }
  }

  @Override
  public Multimap<ConfigUpdatedEvent.UpdateResult, ConfigUpdatedEvent.ConfigUpdateEntry>
      configUpdated(ConfigUpdatedEvent event) {
    return enabled ? global.get().configUpdated(event) : ConfigUpdatedEvent.NO_UPDATES;
  }
}
