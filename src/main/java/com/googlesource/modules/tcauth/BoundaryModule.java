/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.extensions.registration.DynamicSet;
import com.google.gerrit.extensions.restapi.RestCollectionView;
import com.google.gerrit.extensions.restapi.RestModifyView;
import com.google.gerrit.server.git.validators.CommitValidationListener;
import com.google.gerrit.server.git.validators.MergeValidationListener;
import com.google.gerrit.server.git.validators.RefOperationValidationListener;
import com.google.gerrit.server.restapi.project.SetParent;
import com.google.gerrit.server.validators.ProjectCreationValidationListener;
import com.google.inject.AbstractModule;
import com.google.inject.matcher.AbstractMatcher;
import com.google.inject.matcher.Matchers;
import java.lang.reflect.Method;

/** Additional conservative protection for directly received project configuration updates. */
public final class BoundaryModule extends AbstractModule {
  @Override
  protected void configure() {
    DynamicSet.bind(binder(), RefOperationValidationListener.class).to(ConfigRefGuard.class);
    DynamicSet.bind(binder(), CommitValidationListener.class).to(ClassificationValidator.class);
    DynamicSet.bind(binder(), MergeValidationListener.class).to(ClassificationValidator.class);
    DynamicSet.bind(binder(), ProjectCreationValidationListener.class)
        .to(ProjectCreationGuard.class);
    ParentUpdateInterceptor parent = new ParentUpdateInterceptor();
    requestInjection(parent);
    bindInterceptor(
        Matchers.subclassesOf(SetParent.class),
        new AbstractMatcher<Method>() {
          @Override
          public boolean matches(Method method) {
            return method.getName().equals("validateParentUpdate");
          }
        },
        parent);
    ChangeMutationInterceptor mutation = new ChangeMutationInterceptor();
    requestInjection(mutation);
    bindInterceptor(
        new AbstractMatcher<Class<?>>() {
          @Override
          public boolean matches(Class<?> type) {
            if (!RestModifyView.class.isAssignableFrom(type)
                && !RestCollectionView.class.isAssignableFrom(type)) return false;
            for (Method method : type.getDeclaredMethods()) {
              if (ChangeMutationInterceptor.supports(method)) return true;
            }
            return false;
          }
        },
        new AbstractMatcher<Method>() {
          @Override
          public boolean matches(Method method) {
            return ChangeMutationInterceptor.supports(method);
          }
        },
        mutation);
    RestQuotaInterceptor restQuota = new RestQuotaInterceptor();
    requestInjection(restQuota);
    bindInterceptor(
        new AbstractMatcher<Class<?>>() {
          @Override
          public boolean matches(Class<?> type) {
            return type.getName().equals("com.google.gerrit.httpd.restapi.RestApiQuotaEnforcer");
          }
        },
        new AbstractMatcher<Method>() {
          @Override
          public boolean matches(Method method) {
            return method.getName().equals("enforce") && method.getParameterCount() == 2;
          }
        },
        restQuota);
  }
}
