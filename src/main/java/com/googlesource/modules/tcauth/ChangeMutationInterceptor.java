/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.change.AttentionSetEntryResource;
import com.google.gerrit.server.change.ChangeEditResource;
import com.google.gerrit.server.change.ChangeMessageResource;
import com.google.gerrit.server.change.ChangeResource;
import com.google.gerrit.server.change.DraftCommentResource;
import com.google.gerrit.server.change.FileResource;
import com.google.gerrit.server.change.FixResource;
import com.google.gerrit.server.change.HumanCommentResource;
import com.google.gerrit.server.change.ReviewerResource;
import com.google.gerrit.server.change.RevisionResource;
import com.google.gerrit.server.change.VoteResource;
import com.google.inject.Inject;
import java.lang.reflect.Method;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;

/** Applies the policy write ceiling to REST modifications of changes and revisions. */
final class ChangeMutationInterceptor implements MethodInterceptor {
  @Inject private RepositoryPolicyAccess policy;

  static boolean supports(Method method) {
    if (!method.getName().equals("apply")
        || method.isBridge()
        || method.isSynthetic()
        || method.getParameterCount() == 0) return false;
    Class<?> type = method.getParameterTypes()[0];
    return type == ChangeResource.class
        || type == RevisionResource.class
        || type == AttentionSetEntryResource.class
        || type == ChangeEditResource.class
        || type == ChangeMessageResource.class
        || type == DraftCommentResource.class
        || type == FileResource.class
        || type == FixResource.class
        || type == HumanCommentResource.class
        || type == ReviewerResource.class
        || type == VoteResource.class;
  }

  @Override
  public Object invoke(MethodInvocation invocation) throws Throwable {
    Object[] args = invocation.getArguments();
    if (args.length == 0) return invocation.proceed();
    Object resourceArg = args[0];
    if (resourceArg instanceof AttentionSetEntryResource)
      resourceArg = ((AttentionSetEntryResource) resourceArg).getChangeResource();
    else if (resourceArg instanceof ChangeEditResource)
      resourceArg = ((ChangeEditResource) resourceArg).getChangeResource();
    else if (resourceArg instanceof ChangeMessageResource)
      resourceArg = ((ChangeMessageResource) resourceArg).getChangeResource();
    else if (resourceArg instanceof DraftCommentResource)
      resourceArg = ((DraftCommentResource) resourceArg).getRevisionResource();
    else if (resourceArg instanceof FileResource)
      resourceArg = ((FileResource) resourceArg).getRevision();
    else if (resourceArg instanceof FixResource)
      resourceArg = ((FixResource) resourceArg).getRevisionResource();
    else if (resourceArg instanceof HumanCommentResource)
      resourceArg = ((HumanCommentResource) resourceArg).getRevisionResource();
    else if (resourceArg instanceof ReviewerResource)
      resourceArg = ((ReviewerResource) resourceArg).getChangeResource();
    else if (resourceArg instanceof VoteResource)
      resourceArg = ((VoteResource) resourceArg).getReviewer().getChangeResource();
    Project.NameKey project;
    CurrentUser user;
    if (resourceArg instanceof RevisionResource) {
      RevisionResource resource = (RevisionResource) resourceArg;
      project = resource.getProject();
      user = resource.getUser();
    } else if (resourceArg instanceof ChangeResource) {
      ChangeResource resource = (ChangeResource) resourceArg;
      project = resource.getProject();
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
