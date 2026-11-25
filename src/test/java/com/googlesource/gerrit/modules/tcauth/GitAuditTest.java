/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.gerrit.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;

import com.google.gerrit.server.permissions.ProjectPermission;
import com.googlesource.modules.tcauth.GitAudit;
import java.util.List;
import org.junit.Test;

public class GitAuditTest {
  @Test
  public void recognizesOnlyGerrit3145TerminalServiceChecks() {
    assertThat(
            GitAudit.matches(
                "com.google.gerrit.httpd.GitOverHttpServlet$UploadFilter#doFilter",
                ProjectPermission.RUN_UPLOAD_PACK))
        .isTrue();
    assertThat(
            GitAudit.matches(
                "com.google.gerrit.httpd.GitOverHttpServlet$ReceiveFilter#doFilter",
                ProjectPermission.RUN_RECEIVE_PACK))
        .isTrue();
    assertThat(
            GitAudit.matches(
                "com.google.gerrit.sshd.commands.Upload#runImpl",
                ProjectPermission.RUN_UPLOAD_PACK))
        .isTrue();
    assertThat(
            GitAudit.matches(
                "com.google.gerrit.sshd.commands.Receive#runImpl",
                ProjectPermission.RUN_RECEIVE_PACK))
        .isTrue();
    assertThat(
            GitAudit.matches(
                "com.google.gerrit.httpd.GitOverHttpServlet$Resolver#open",
                ProjectPermission.ACCESS))
        .isFalse();
    assertThat(
            GitAudit.matches(
                "com.google.gerrit.sshd.commands.Upload#runImpl",
                ProjectPermission.RUN_RECEIVE_PACK))
        .isFalse();
    assertThat(GitAudit.matches("com.example.Plugin#probe", ProjectPermission.RUN_UPLOAD_PACK))
        .isFalse();
  }

  @Test
  public void sshLookupRequiresBothFramesAndExactCommandToken() {
    List<String> frames =
        List.of(
            "com.google.gerrit.server.args4j.ProjectHandler#parseArguments",
            "com.google.gerrit.sshd.AbstractGitCommand$1#executeParseCommand");
    assertThat(GitAudit.sshLookupService("SSH git-upload-pack repo", frames))
        .isEqualTo(ProjectPermission.RUN_UPLOAD_PACK);
    assertThat(GitAudit.sshLookupService("SSH git-receive-pack repo", frames))
        .isEqualTo(ProjectPermission.RUN_RECEIVE_PACK);
    assertThat(GitAudit.sshLookupService("SSH git-upload-pack-extra repo", frames)).isNull();
    assertThat(GitAudit.sshLookupService("SSH git-upload-pack repo", List.of(frames.get(0))))
        .isNull();
    assertThat(GitAudit.sshLookupService("SSH git-upload-pack repo", List.of(frames.get(1))))
        .isNull();
  }

  @Test
  public void auditFieldsCannotAddLogLines() {
    assertThat(GitAudit.safeField("a\nb\rc\td\u0000")).isEqualTo("a?b?c?d?");
  }
}
