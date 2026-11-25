/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

// Copyright (C) 2026 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import java.net.InetAddress;
import org.junit.Test;

public class IpSubnetPolicyEvaluatorTest {
  @Test
  public void blockListPrecedesAllowList() throws Exception {
    InetAddress ip = InetAddress.getByName("10.1.2.3");
    IpSubnetPolicyEvaluator.CompiledPolicy globalPolicy =
        new IpSubnetPolicyEvaluator.CompiledPolicy(
            ImmutableList.of(CidrMatcher.Cidr.parse("10.0.0.0/8")),
            ImmutableList.of(CidrMatcher.Cidr.parse("10.1.0.0/16")));

    IpSubnetPolicyEvaluator.Evaluation eval =
        IpSubnetPolicyEvaluator.evaluate(
            ip, globalPolicy, IpSubnetPolicyEvaluator.ProjectPolicy.DISABLED);

    assertThat(eval.allow()).isFalse();
    assertThat(eval.reason()).isEqualTo(IpSubnetPolicyEvaluator.DecisionReason.DENY_GLOBAL_BLOCK);
    assertThat(eval.matchedRule()).hasValue("10.1.0.0/16");
  }

  @Test
  public void globalAllowGateAppliedBeforeProjectPolicy() throws Exception {
    InetAddress ip = InetAddress.getByName("192.0.2.5");

    IpSubnetPolicyEvaluator.CompiledPolicy globalPolicy =
        new IpSubnetPolicyEvaluator.CompiledPolicy(
            ImmutableList.of(CidrMatcher.Cidr.parse("10.0.0.0/8")), ImmutableList.of());
    IpSubnetPolicyEvaluator.ProjectPolicy projectPolicy =
        new IpSubnetPolicyEvaluator.ProjectPolicy(
            true,
            IpSubnetPolicyEvaluator.Mode.ENFORCE,
            new IpSubnetPolicyEvaluator.CompiledPolicy(
                ImmutableList.of(CidrMatcher.Cidr.parse("0.0.0.0/0")), ImmutableList.of()),
            false,
            java.util.Optional.empty());

    IpSubnetPolicyEvaluator.Evaluation eval =
        IpSubnetPolicyEvaluator.evaluate(ip, globalPolicy, projectPolicy);

    assertThat(eval.allow()).isFalse();
    assertThat(eval.reason())
        .isEqualTo(IpSubnetPolicyEvaluator.DecisionReason.DENY_GLOBAL_ALLOW_MISS);
  }

  @Test
  public void projectPolicyDisabledAllowsAfterGlobalChecks() throws Exception {
    InetAddress ip = InetAddress.getByName("198.51.100.10");

    IpSubnetPolicyEvaluator.Evaluation eval =
        IpSubnetPolicyEvaluator.evaluate(
            ip,
            IpSubnetPolicyEvaluator.CompiledPolicy.EMPTY,
            IpSubnetPolicyEvaluator.ProjectPolicy.DISABLED);

    assertThat(eval.allow()).isTrue();
    assertThat(eval.reason())
        .isEqualTo(IpSubnetPolicyEvaluator.DecisionReason.ALLOW_PROJECT_POLICY_DISABLED);
  }

  @Test
  public void projectModeLogOnlyNeverDenies() throws Exception {
    InetAddress ip = InetAddress.getByName("10.9.5.2");
    IpSubnetPolicyEvaluator.ProjectPolicy projectPolicy =
        new IpSubnetPolicyEvaluator.ProjectPolicy(
            true,
            IpSubnetPolicyEvaluator.Mode.LOG_ONLY,
            new IpSubnetPolicyEvaluator.CompiledPolicy(
                ImmutableList.of(), ImmutableList.of(CidrMatcher.Cidr.parse("10.0.0.0/8"))),
            false,
            java.util.Optional.empty());

    IpSubnetPolicyEvaluator.Evaluation eval =
        IpSubnetPolicyEvaluator.evaluate(
            ip, IpSubnetPolicyEvaluator.CompiledPolicy.EMPTY, projectPolicy);

    assertThat(eval.allow()).isTrue();
    assertThat(eval.reason())
        .isEqualTo(IpSubnetPolicyEvaluator.DecisionReason.ALLOW_LOG_ONLY_PROJECT_BLOCK);
  }

  @Test
  public void invalidProjectPolicyEnforceDenies() throws Exception {
    InetAddress ip = InetAddress.getByName("203.0.113.11");
    IpSubnetPolicyEvaluator.ProjectPolicy projectPolicy =
        IpSubnetPolicyEvaluator.ProjectPolicy.invalid(
            IpSubnetPolicyEvaluator.Mode.ENFORCE, "bad CIDR");

    IpSubnetPolicyEvaluator.Evaluation eval =
        IpSubnetPolicyEvaluator.evaluate(
            ip, IpSubnetPolicyEvaluator.CompiledPolicy.EMPTY, projectPolicy);

    assertThat(eval.allow()).isFalse();
    assertThat(eval.reason())
        .isEqualTo(IpSubnetPolicyEvaluator.DecisionReason.DENY_INVALID_PROJECT_POLICY);
  }
}
