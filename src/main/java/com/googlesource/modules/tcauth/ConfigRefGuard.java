/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.RefNames;
import com.google.gerrit.server.events.RefReceivedEvent;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.git.validators.RefOperationValidationListener;
import com.google.gerrit.server.git.validators.ValidationMessage;
import com.google.gerrit.server.project.ProjectConfig;
import com.google.gerrit.server.validators.ValidationException;
import com.google.inject.Inject;
import java.util.Collections;
import java.util.List;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;

/** Checks direct updates against the old and proposed project configuration. */
public final class ConfigRefGuard implements RefOperationValidationListener {
  private final TradeComplianceCapability capability;
  private final RepositoryPolicyAccess policy;
  private final GitRepositoryManager repositories;
  private final ProjectConfig.Factory configs;

  @Inject
  public ConfigRefGuard(
      TradeComplianceCapability capability,
      RepositoryPolicyAccess policy,
      GitRepositoryManager repositories,
      ProjectConfig.Factory configs) {
    this.capability = capability;
    this.policy = policy;
    this.repositories = repositories;
    this.configs = configs;
  }

  @Override
  public List<ValidationMessage> onRefOperation(RefReceivedEvent event) throws ValidationException {
    if (!RefNames.REFS_CONFIG.equals(event.getRefName())) return Collections.emptyList();
    boolean changed;
    try (Repository repository = repositories.openRepository(event.getProjectNameKey());
        RevWalk walk = new RevWalk(repository)) {
      ProjectConfig oldConfig = configs.create(event.getProjectNameKey());
      ProjectConfig newConfig = configs.create(event.getProjectNameKey());
      oldConfig.load(
          walk,
          ObjectId.zeroId().equals(event.command.getOldId())
              ? null
              : walk.parseCommit(event.command.getOldId()));
      newConfig.load(
          walk,
          ObjectId.zeroId().equals(event.command.getNewId())
              ? null
              : walk.parseCommit(event.command.getNewId()));
      changed = ClassificationValidator.changed(oldConfig, newConfig);
    } catch (Exception e) {
      throw new ValidationException("Cannot validate project configuration", e);
    }
    if (changed
        && (event.user == null
            || !capability.canEdit(event.user)
            || policy.forCurrentRequest(event.getProjectNameKey(), event.user) != Access.WRITE)) {
      throw new ValidationException(
          "Project configuration updates require Trade Compliance authority and write access");
    }
    return Collections.emptyList();
  }
}
