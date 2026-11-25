/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.BranchNameKey;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.RefNames;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.events.CommitReceivedEvent;
import com.google.gerrit.server.git.CodeReviewCommit;
import com.google.gerrit.server.git.validators.CommitValidationException;
import com.google.gerrit.server.git.validators.CommitValidationListener;
import com.google.gerrit.server.git.validators.CommitValidationMessage;
import com.google.gerrit.server.git.validators.MergeValidationException;
import com.google.gerrit.server.git.validators.MergeValidationListener;
import com.google.gerrit.server.project.ProjectConfig;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Inject;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.Repository;

/** Rechecks classification and parent edits on upload and immediately before merge. */
public final class ClassificationValidator
    implements CommitValidationListener, MergeValidationListener {
  private final ProjectConfig.Factory configs;
  private final TradeComplianceCapability capability;
  private final RepositoryPolicyAccess policy;

  @Inject
  public ClassificationValidator(
      ProjectConfig.Factory configs,
      TradeComplianceCapability capability,
      RepositoryPolicyAccess policy) {
    this.configs = configs;
    this.capability = capability;
    this.policy = policy;
  }

  @Override
  public boolean shouldValidateAllCommits() {
    return true;
  }

  @Override
  public List<CommitValidationMessage> onCommitReceived(CommitReceivedEvent event)
      throws CommitValidationException {
    if (!RefNames.REFS_CONFIG.equals(event.getBranchNameKey().branch()))
      return Collections.emptyList();
    try {
      ProjectConfig proposed = configs.create(event.getProjectNameKey());
      proposed.load(event.revWalk, event.commit);
      ProjectConfig previous = configs.create(event.getProjectNameKey());
      previous.load(
          event.revWalk, event.commit.getParentCount() == 0 ? null : event.commit.getParent(0));
      if (changed(previous, proposed) && !authorized(event.getProjectNameKey(), event.user)) {
        throw new CommitValidationException(
            "Classification or parent changes require Trade Compliance authority and write access");
      }
      return Collections.emptyList();
    } catch (IOException | ConfigInvalidException e) {
      throw new CommitValidationException("Cannot validate project configuration", e);
    }
  }

  @Override
  public void onPreMerge(
      Repository repo,
      CodeReviewCommit.CodeReviewRevWalk walk,
      CodeReviewCommit commit,
      ProjectState project,
      BranchNameKey branch,
      PatchSet.Id patchSet,
      IdentifiedUser caller)
      throws MergeValidationException {
    if (!RefNames.REFS_CONFIG.equals(branch.branch())) return;
    try {
      ProjectConfig previous = configs.create(project.getNameKey());
      previous.load(repo);
      ProjectConfig proposed = configs.create(project.getNameKey());
      proposed.load(walk, commit);
      if (changed(previous, proposed) && !authorized(project.getNameKey(), caller)) {
        throw new MergeValidationException(
            "Classification or parent changes require Trade Compliance authority and write access");
      }
    } catch (IOException | ConfigInvalidException e) {
      throw new MergeValidationException("Cannot validate project configuration", e);
    }
  }

  private boolean authorized(Project.NameKey project, IdentifiedUser user) {
    return user != null
        && capability.canEdit(user)
        && policy.forCurrentRequest(project, user) == Access.WRITE;
  }

  public static boolean changed(ProjectConfig oldConfig, ProjectConfig newConfig) {
    return !Objects.equals(oldConfig.getProject().getParent(), newConfig.getProject().getParent())
        || !Arrays.equals(
            oldConfig.getPluginConfig("trade-compliance").getStringList("classification"),
            newConfig.getPluginConfig("trade-compliance").getStringList("classification"))
        || !Arrays.equals(
            oldConfig
                .getPluginConfig("trade-compliance")
                .getStringList("removeInheritedClassification"),
            newConfig
                .getPluginConfig("trade-compliance")
                .getStringList("removeInheritedClassification"));
  }
}
