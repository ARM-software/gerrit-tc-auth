/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.inject.AbstractModule;
import com.google.inject.Scopes;
import com.google.inject.name.Names;

/** Batch module retains the same fail-closed policy as interactive requests. */
public final class TcAuthBatchModule extends AbstractModule {
  @Override
  protected void configure() {
    bind(PermissionBackend.class).to(TcPermissionBackend.class).in(Scopes.SINGLETON);
    bind(Catalogue.class).asEagerSingleton();
    bindConstant().annotatedWith(Names.named("tcAuthBatch")).to(true);
  }
}
