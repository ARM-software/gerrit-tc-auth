/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.server.config.AllUsersName;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import com.google.gerrit.server.restapi.project.RepoMetaDataUpdater;
import com.google.gerrit.server.restapi.project.SetParent;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.matcher.AbstractMatcher;
import com.google.inject.matcher.Matchers;
import java.lang.reflect.Method;
import org.eclipse.jgit.lib.Config;
import org.junit.Test;

public class ParentUpdateInterceptorTest {
  @Test
  public void guiceInterceptsTheActualSetParentMethod() throws Exception {
    TradeComplianceCapability capability = mock(TradeComplianceCapability.class);
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    IdentifiedUser user = mock(IdentifiedUser.class);
    Project.NameKey project = Project.nameKey("child");
    ProjectCache cache = mock(ProjectCache.class);
    ProjectState state = mock(ProjectState.class);
    Project projectData = mock(Project.class);
    when(cache.get(project)).thenReturn(java.util.Optional.of(state));
    when(state.getProject()).thenReturn(projectData);
    when(projectData.getParent()).thenReturn(Project.nameKey("old-parent"));
    SetParent target =
        Guice.createInjector(
                new AbstractModule() {
                  @Override
                  protected void configure() {
                    bind(TradeComplianceCapability.class).toInstance(capability);
                    bind(RepositoryPolicyAccess.class).toInstance(policy);
                    bind(PermissionBackend.class).toInstance(mock(PermissionBackend.class));
                    bind(ProjectCache.class).toInstance(cache);
                    bind(AllProjectsName.class).toInstance(new AllProjectsName("All-Projects"));
                    bind(AllUsersName.class).toInstance(new AllUsersName("All-Users"));
                    bind(RepoMetaDataUpdater.class).toInstance(mock(RepoMetaDataUpdater.class));
                    bind(Config.class)
                        .annotatedWith(GerritServerConfig.class)
                        .toInstance(new Config());
                    ParentUpdateInterceptor interceptor = new ParentUpdateInterceptor();
                    requestInjection(interceptor);
                    bindInterceptor(
                        Matchers.subclassesOf(SetParent.class),
                        new AbstractMatcher<Method>() {
                          @Override
                          public boolean matches(Method method) {
                            return method.getName().equals("validateParentUpdate");
                          }
                        },
                        interceptor);
                    bind(SetParent.class);
                  }
                })
            .getInstance(SetParent.class);
    when(capability.canEdit(user)).thenReturn(true);
    when(policy.forCurrentRequest(project, user)).thenReturn(Access.READ);
    assertThrows(
        AuthException.class, () -> target.validateParentUpdate(project, user, "parent", false));
  }
}
