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

import com.google.common.collect.ImmutableList;
import java.net.InetAddress;
import java.util.Optional;

final class IpSubnetPolicyEvaluator {
  enum Mode {
    ENFORCE,
    LOG_ONLY
  }

  enum DecisionReason {
    ALLOW,
    ALLOW_PROJECT_POLICY_DISABLED,
    ALLOW_MISSING_REMOTE_PEER,
    ALLOW_GLOBAL_POLICY_ERROR,
    ALLOW_INVALID_PROJECT_POLICY_LOG_ONLY,
    ALLOW_LOG_ONLY_PROJECT_BLOCK,
    ALLOW_LOG_ONLY_PROJECT_ALLOW_MISS,
    DENY_GLOBAL_BLOCK,
    DENY_GLOBAL_ALLOW_MISS,
    DENY_MISSING_REMOTE_PEER,
    DENY_GLOBAL_POLICY_ERROR,
    DENY_INVALID_PROJECT_POLICY,
    DENY_PROJECT_BLOCK,
    DENY_PROJECT_ALLOW_MISS
  }

  record Evaluation(boolean allow, DecisionReason reason, Optional<String> matchedRule) {}

  static final class CompiledPolicy {
    static final CompiledPolicy EMPTY = new CompiledPolicy(ImmutableList.of(), ImmutableList.of());

    final ImmutableList<CidrMatcher.Cidr> allowed;
    final ImmutableList<CidrMatcher.Cidr> blocked;

    CompiledPolicy(
        ImmutableList<CidrMatcher.Cidr> allowed, ImmutableList<CidrMatcher.Cidr> blocked) {
      this.allowed = allowed;
      this.blocked = blocked;
    }

    CompiledPolicy merge(CompiledPolicy other) {
      return new CompiledPolicy(
          ImmutableList.<CidrMatcher.Cidr>builder().addAll(allowed).addAll(other.allowed).build(),
          ImmutableList.<CidrMatcher.Cidr>builder().addAll(blocked).addAll(other.blocked).build());
    }
  }

  static final class ProjectPolicy {
    static final ProjectPolicy DISABLED =
        new ProjectPolicy(false, Mode.ENFORCE, CompiledPolicy.EMPTY, false, Optional.empty());

    final boolean enabled;
    final Mode mode;
    final CompiledPolicy compiledPolicy;
    final boolean invalid;
    final Optional<String> invalidMessage;

    ProjectPolicy(
        boolean enabled,
        Mode mode,
        CompiledPolicy compiledPolicy,
        boolean invalid,
        Optional<String> invalidMessage) {
      this.enabled = enabled;
      this.mode = mode;
      this.compiledPolicy = compiledPolicy;
      this.invalid = invalid;
      this.invalidMessage = invalidMessage;
    }

    static ProjectPolicy invalid(Mode mode, String message) {
      return new ProjectPolicy(true, mode, CompiledPolicy.EMPTY, true, Optional.of(message));
    }
  }

  static Evaluation evaluate(
      InetAddress ip, CompiledPolicy globalPolicy, ProjectPolicy projectPolicy) {
    Optional<CidrMatcher.Cidr> globalBlocked = findFirstMatch(globalPolicy.blocked, ip);
    if (globalBlocked.isPresent()) {
      return new Evaluation(
          false, DecisionReason.DENY_GLOBAL_BLOCK, Optional.of(globalBlocked.get().toString()));
    }

    if (!globalPolicy.allowed.isEmpty() && findFirstMatch(globalPolicy.allowed, ip).isEmpty()) {
      return new Evaluation(false, DecisionReason.DENY_GLOBAL_ALLOW_MISS, Optional.empty());
    }

    if (!projectPolicy.enabled) {
      return new Evaluation(true, DecisionReason.ALLOW_PROJECT_POLICY_DISABLED, Optional.empty());
    }

    if (projectPolicy.invalid) {
      if (projectPolicy.mode == Mode.LOG_ONLY) {
        return new Evaluation(
            true, DecisionReason.ALLOW_INVALID_PROJECT_POLICY_LOG_ONLY, Optional.empty());
      }
      return new Evaluation(false, DecisionReason.DENY_INVALID_PROJECT_POLICY, Optional.empty());
    }

    Optional<CidrMatcher.Cidr> projectBlocked =
        findFirstMatch(projectPolicy.compiledPolicy.blocked, ip);
    if (projectBlocked.isPresent()) {
      if (projectPolicy.mode == Mode.LOG_ONLY) {
        return new Evaluation(
            true,
            DecisionReason.ALLOW_LOG_ONLY_PROJECT_BLOCK,
            Optional.of(projectBlocked.get().toString()));
      }
      return new Evaluation(
          false, DecisionReason.DENY_PROJECT_BLOCK, Optional.of(projectBlocked.get().toString()));
    }

    if (!projectPolicy.compiledPolicy.allowed.isEmpty()
        && findFirstMatch(projectPolicy.compiledPolicy.allowed, ip).isEmpty()) {
      if (projectPolicy.mode == Mode.LOG_ONLY) {
        return new Evaluation(
            true, DecisionReason.ALLOW_LOG_ONLY_PROJECT_ALLOW_MISS, Optional.empty());
      }
      return new Evaluation(false, DecisionReason.DENY_PROJECT_ALLOW_MISS, Optional.empty());
    }

    return new Evaluation(true, DecisionReason.ALLOW, Optional.empty());
  }

  private static Optional<CidrMatcher.Cidr> findFirstMatch(
      ImmutableList<CidrMatcher.Cidr> cidrs, InetAddress ip) {
    for (CidrMatcher.Cidr cidr : cidrs) {
      if (cidr.matches(ip)) {
        return Optional.of(cidr);
      }
    }
    return Optional.empty();
  }

  private IpSubnetPolicyEvaluator() {}
}
