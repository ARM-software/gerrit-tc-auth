/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;

import com.google.gerrit.entities.Project;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.log4j.AppenderSkeleton;
import org.apache.log4j.Level;
import org.apache.log4j.Logger;
import org.apache.log4j.spi.LoggingEvent;
import org.junit.Test;

public class SubnetDiagnosticTest {
  @Test
  public void logOnlyWouldDenyIsDiagnosticAndDeduplicatedWithinOriginScope() throws Exception {
    Logger logger = Logger.getLogger(SubnetPolicy.class);
    Level previousLevel = logger.getLevel();
    logger.setLevel(Level.INFO);
    List<LoggingEvent> records = new ArrayList<>();
    AppenderSkeleton appender =
        new AppenderSkeleton() {
          @Override
          protected void append(LoggingEvent event) {
            records.add(event);
          }

          @Override
          public boolean requiresLayout() {
            return false;
          }

          @Override
          public void close() {}
        };
    logger.addAppender(appender);
    InetAddress ip = InetAddress.getByName("192.0.2.10");
    IpSubnetPolicyEvaluator.Evaluation denied =
        new IpSubnetPolicyEvaluator.Evaluation(
            true,
            IpSubnetPolicyEvaluator.DecisionReason.ALLOW_LOG_ONLY_PROJECT_BLOCK,
            Optional.of("192.0.2.0/24"));
    try (OriginContext.Scope scope = OriginContext.withAddress(ip)) {
      SubnetPolicy.reportDiagnostic(Project.nameKey("example"), ip, denied);
      SubnetPolicy.reportDiagnostic(Project.nameKey("example"), ip, denied);
      assertThat(records).hasSize(1);
      assertThat(records.get(0).getLevel()).isEqualTo(Level.INFO);
      assertThat(records.get(0).getRenderedMessage()).contains("subnet_policy=log_only");
      assertThat(records.get(0).getRenderedMessage()).doesNotContain("policy_denied");
      SubnetPolicy.reportDiagnostic(
          Project.nameKey("example"),
          ip,
          new IpSubnetPolicyEvaluator.Evaluation(
              true,
              IpSubnetPolicyEvaluator.DecisionReason.ALLOW_LOG_ONLY_PROJECT_ALLOW_MISS,
              Optional.empty()));
      SubnetPolicy.reportDiagnostic(
          Project.nameKey("example"),
          ip,
          new IpSubnetPolicyEvaluator.Evaluation(
              true,
              IpSubnetPolicyEvaluator.DecisionReason.ALLOW_INVALID_PROJECT_POLICY_LOG_ONLY,
              Optional.empty()));
      assertThat(records).hasSize(3);
    } finally {
      logger.removeAppender(appender);
      logger.setLevel(previousLevel);
    }
  }
}
