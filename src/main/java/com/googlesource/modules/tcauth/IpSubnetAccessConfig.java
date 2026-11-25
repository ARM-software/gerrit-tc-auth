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

import com.google.gerrit.server.config.SitePaths;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.nio.file.Path;

@Singleton
final class IpSubnetAccessConfig {
  static final String PLUGIN_NAME = "access-ipsubnet";
  private final Path globalPolicyPath;

  @Inject
  IpSubnetAccessConfig(SitePaths sitePaths) {
    this.globalPolicyPath = sitePaths.resolve("etc/" + PLUGIN_NAME + ".config");
  }

  Path globalPolicyPath() {
    return globalPolicyPath;
  }
}
