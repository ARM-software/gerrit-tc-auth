/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.change.ChangeResource;
import com.google.gerrit.server.project.ProjectResource;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import javax.servlet.http.HttpServletRequest;
import org.aopalliance.intercept.MethodInvocation;
import org.junit.Test;

public class RestQuotaInterceptorTest {
  @Test
  public void checksMutationsForChangeAndProjectAndAllowsSafeReads() throws Throwable {
    RepositoryPolicyAccess policy = mock(RepositoryPolicyAccess.class);
    RestQuotaInterceptor interceptor = new RestQuotaInterceptor();
    Guice.createInjector(
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(RepositoryPolicyAccess.class).toInstance(policy);
              }
            })
        .injectMembers(interceptor);

    Project.NameKey project = Project.nameKey("example");
    CurrentUser user = mock(CurrentUser.class);
    ChangeResource change = mock(ChangeResource.class);
    when(change.getProject()).thenReturn(project);
    when(change.getUser()).thenReturn(user);
    ProjectResource projectResource = mock(ProjectResource.class);
    when(projectResource.getNameKey()).thenReturn(project);
    when(projectResource.getUser()).thenReturn(user);
    HttpServletRequest request = mock(HttpServletRequest.class);
    MethodInvocation invocation = mock(MethodInvocation.class);
    when(request.getMethod()).thenReturn("POST");
    when(policy.forCurrentRequest(project, user)).thenReturn(Access.READ);
    when(invocation.getArguments()).thenReturn(new Object[] {change, request});
    assertThrows(AuthException.class, () -> interceptor.invoke(invocation));
    when(invocation.getArguments()).thenReturn(new Object[] {projectResource, request});
    assertThrows(AuthException.class, () -> interceptor.invoke(invocation));
    when(policy.forCurrentRequest(project, user)).thenReturn(Access.WRITE);
    interceptor.invoke(invocation);
    verify(invocation).proceed();
    when(request.getMethod()).thenReturn("GET");
    when(policy.forCurrentRequest(project, user)).thenReturn(Access.NONE);
    interceptor.invoke(invocation);
    verify(invocation, org.mockito.Mockito.times(2)).proceed();
  }
}
