/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.change.ChangeResource;
import com.google.gerrit.server.project.ProjectResource;
import com.google.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;

/** Protects HTTP mutations after the top-level project or change has been resolved. */
final class RestQuotaInterceptor implements MethodInterceptor {
  @Inject private RepositoryPolicyAccess policy;

  @Override
  public Object invoke(MethodInvocation invocation) throws Throwable {
    Object[] args = invocation.getArguments();
    HttpServletRequest request = (HttpServletRequest) args[1];
    String method = request.getMethod();
    if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) {
      return invocation.proceed();
    }
    Project.NameKey project;
    CurrentUser user;
    if (args[0] instanceof ChangeResource) {
      ChangeResource resource = (ChangeResource) args[0];
      project = resource.getProject();
      user = resource.getUser();
    } else if (args[0] instanceof ProjectResource) {
      ProjectResource resource = (ProjectResource) args[0];
      project = resource.getNameKey();
      user = resource.getUser();
    } else {
      return invocation.proceed();
    }
    if (policy.forCurrentRequest(project, user) != Access.WRITE) {
      throw new AuthException("Trade compliance policy denies modification");
    }
    return invocation.proceed();
  }
}
