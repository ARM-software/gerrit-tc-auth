/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Project;
import com.google.inject.Inject;
import java.util.Optional;
import java.util.Set;

/** Captures a notification decision against a single catalogue generation. */
public final class NotificationAccess {
  public record Decision(Disclosure disclosure, long generation, String destination) {}

  private final ClassificationResolver resolver;
  private final Catalogue catalogue;

  @Inject
  NotificationAccess(ClassificationResolver resolver, Catalogue catalogue) {
    this.resolver = resolver;
    this.catalogue = catalogue;
  }

  public Decision forProject(Project.NameKey project, Channel channel, String destination) {
    Catalogue.Snapshot snapshot = catalogue.snapshot();
    Optional<Set<String>> ids = resolver.resolve(project);
    Disclosure result =
        ids.isPresent() ? snapshot.notification(ids.get(), channel, destination) : Disclosure.DENY;
    return new Decision(result, snapshot.generation(), destination);
  }
}
