/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.BranchNameKey;
import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.RefNames;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.git.CodeReviewCommit;
import com.google.gerrit.server.git.validators.MergeValidationException;
import com.google.gerrit.server.project.ProjectConfig;
import com.google.gerrit.server.project.ProjectState;
import com.googlesource.modules.tcauth.Access;
import com.googlesource.modules.tcauth.ClassificationValidator;
import com.googlesource.modules.tcauth.RepositoryPolicyAccess;
import com.googlesource.modules.tcauth.TradeComplianceCapability;
import org.eclipse.jgit.lib.Repository;
import org.junit.Test;

public class ClassificationValidatorTest {
  @Test
  public void comparesAssignmentsRemovalsAndParent() {
    ProjectConfig oldConfig = config("parent", new String[] {"A"}, new String[] {"B"});
    assertThat(
            ClassificationValidator.changed(
                oldConfig, config("parent", new String[] {"A"}, new String[] {"B"})))
        .isFalse();
    assertThat(
            ClassificationValidator.changed(
                oldConfig, config("parent", new String[] {"C"}, new String[] {"B"})))
        .isTrue();
    assertThat(
            ClassificationValidator.changed(
                oldConfig, config("parent", new String[] {"A"}, new String[0])))
        .isTrue();
    assertThat(
            ClassificationValidator.changed(
                oldConfig, config("other", new String[] {"A"}, new String[] {"B"})))
        .isTrue();
  }

  @Test
  public void mergeRechecksCurrentAuthorityAndOrigin() throws Exception {
    Project.NameKey name = Project.nameKey("example");
    ProjectConfig.Factory factory = mock(ProjectConfig.Factory.class);
    ProjectConfig before = config("parent", new String[] {"A"}, new String[0]);
    ProjectConfig after = config("parent", new String[] {"B"}, new String[0]);
    when(factory.create(name)).thenReturn(before, after);
    TradeComplianceCapability capability = mock(TradeComplianceCapability.class);
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    IdentifiedUser caller = mock(IdentifiedUser.class);
    ProjectState state = mock(ProjectState.class);
    when(state.getNameKey()).thenReturn(name);
    ClassificationValidator validator = new ClassificationValidator(factory, capability, policy);
    Repository repo = mock(Repository.class);
    CodeReviewCommit.CodeReviewRevWalk walk = mock(CodeReviewCommit.CodeReviewRevWalk.class);
    CodeReviewCommit commit = mock(CodeReviewCommit.class);
    BranchNameKey branch = BranchNameKey.create(name, RefNames.REFS_CONFIG);
    assertThrows(
        MergeValidationException.class,
        () -> validator.onPreMerge(repo, walk, commit, state, branch, null, caller));
    when(factory.create(name)).thenReturn(before, after);
    when(capability.canEdit(caller)).thenReturn(true);
    when(policy.forCurrentRequest(name, caller)).thenReturn(Access.READ);
    assertThrows(
        MergeValidationException.class,
        () -> validator.onPreMerge(repo, walk, commit, state, branch, null, caller));
    when(factory.create(name)).thenReturn(before, after);
    when(policy.forCurrentRequest(name, caller)).thenReturn(Access.WRITE);
    validator.onPreMerge(repo, walk, commit, state, branch, null, caller);
  }

  private static ProjectConfig config(String parent, String[] assignments, String[] removals) {
    ProjectConfig config = mock(ProjectConfig.class);
    Project project = mock(Project.class);
    PluginConfig plugin = mock(PluginConfig.class);
    when(config.getProject()).thenReturn(project);
    when(project.getParent()).thenReturn(Project.nameKey(parent));
    when(config.getPluginConfig("trade-compliance")).thenReturn(plugin);
    when(plugin.getStringList("classification")).thenReturn(assignments);
    when(plugin.getStringList("removeInheritedClassification")).thenReturn(removals);
    return config;
  }
}
