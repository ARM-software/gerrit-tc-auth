/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.IdentifiedUser;
import com.google.inject.Inject;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;

/** Protects parent changes through the Gerrit SetParent REST implementation. */
final class ParentUpdateInterceptor implements MethodInterceptor {
  @Inject private TradeComplianceCapability capability;
  @Inject private RepositoryPolicyAccess policy;

  @Override
  public Object invoke(MethodInvocation invocation) throws Throwable {
    Object[] args = invocation.getArguments();
    Project.NameKey project = (Project.NameKey) args[0];
    IdentifiedUser user = (IdentifiedUser) args[1];
    if (!capability.canEdit(user) || policy.forCurrentRequest(project, user) != Access.WRITE) {
      throw new AuthException("Parent changes require Trade Compliance authority and write access");
    }
    return invocation.proceed();
  }
}
