/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.extensions.registration.DynamicSet;
import com.google.gerrit.lifecycle.LifecycleModule;
import com.google.gerrit.server.config.GerritConfigListener;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.inject.Scopes;
import com.google.inject.name.Names;

/** System module installed with gerrit.installModule. */
public final class TcAuthModule extends LifecycleModule {
  @Override
  protected void configure() {
    bind(PermissionBackend.class).to(TcPermissionBackend.class).in(Scopes.SINGLETON);
    bind(Catalogue.class).asEagerSingleton();
    bindConstant().annotatedWith(Names.named("tcAuthBatch")).to(false);
    install(new BoundaryModule());
    listener().to(Catalogue.class);
    listener().to(TradeComplianceCapability.class);
    DynamicSet.bind(binder(), GerritConfigListener.class).to(SubnetPolicy.class);
  }
}
