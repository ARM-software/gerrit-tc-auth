/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.RefNames;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.events.RefReceivedEvent;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.project.ProjectConfig;
import com.google.gerrit.server.validators.ValidationException;
import com.googlesource.modules.tcauth.ConfigRefGuard;
import com.googlesource.modules.tcauth.RepositoryPolicyAccess;
import com.googlesource.modules.tcauth.TradeComplianceCapability;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.transport.ReceiveCommand;
import org.junit.Test;

public class ConfigRefGuardTest {
  @Test
  public void unavailableConfigurationFailsClosed() throws Exception {
    TradeComplianceCapability capability = mock(TradeComplianceCapability.class);
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    IdentifiedUser user = mock(IdentifiedUser.class);
    RefReceivedEvent event = event(RefNames.REFS_CONFIG, user);
    GitRepositoryManager repositories = mock(GitRepositoryManager.class);
    when(repositories.openRepository(event.getProjectNameKey()))
        .thenThrow(new java.io.IOException());
    ConfigRefGuard guard =
        new ConfigRefGuard(capability, policy, repositories, mock(ProjectConfig.Factory.class));
    assertThrows(ValidationException.class, () -> guard.onRefOperation(event));
  }

  @Test
  public void unrelatedRefsAreUnaffected() throws Exception {
    ConfigRefGuard guard =
        new ConfigRefGuard(
            mock(TradeComplianceCapability.class),
            mock(RepositoryPolicyAccess.class),
            mock(GitRepositoryManager.class),
            mock(ProjectConfig.Factory.class));
    guard.onRefOperation(event("refs/heads/main", null));
    assertThrows(
        ValidationException.class, () -> guard.onRefOperation(event(RefNames.REFS_CONFIG, null)));
  }

  private static RefReceivedEvent event(String ref, IdentifiedUser user) {
    RefReceivedEvent event = new RefReceivedEvent();
    event.user = user;
    event.project = mock(Project.class);
    when(event.project.getNameKey()).thenReturn(Project.nameKey("test"));
    event.command = new ReceiveCommand(ObjectId.zeroId(), ObjectId.zeroId(), ref);
    return event;
  }
}
