/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;

import com.google.gerrit.entities.Project;
import com.google.gerrit.server.permissions.ProjectPermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.Test;

public class GitAuditEmissionTest {
  @Test
  public void policyRefusalEmitsWarning() {
    Logger logger = Logger.getLogger(GitAudit.class);
    List<LoggingEvent> records = new ArrayList<>();
    AppenderSkeleton handler =
        new AppenderSkeleton() {
          @Override
          protected void append(LoggingEvent record) {
            records.add(record);
          }

          @Override
          public boolean requiresLayout() {
            return false;
          }

          @Override
          public void close() {}
        };
    logger.addAppender(handler);
    try {
      GitAudit.denied(
          "com.google.gerrit.sshd.commands.Receive#runImpl",
          ProjectPermission.RUN_RECEIVE_PACK,
          Project.nameKey("example"),
          null,
          new RepositoryPolicyAccess.Decision(
              Access.READ,
              "origin_limit",
              Optional.of(Set.of("A")),
              mock(Catalogue.Snapshot.class),
              Optional.empty()));
      assertThat(records).hasSize(1);
      assertThat(records.get(0).getLevel()).isEqualTo(Level.WARN);
      assertThat(records.get(0).getRenderedMessage()).contains("outcome=policy_denied");
    } finally {
      logger.removeAppender(handler);
    }
  }
}
