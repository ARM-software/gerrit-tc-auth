/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.server.permissions.ProjectPermission;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import java.util.Set;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import org.junit.Test;

public class GitAuditFastPathTest {
  @Test
  public void nonGitHttpIsScopedAndNestedGitServiceRestoresIt() throws Exception {
    HttpServletRequest api = request("GET", "/changes/", null);
    HttpServletRequest git = request("GET", "/repo/info/refs", "git-upload-pack");
    ServletResponse response = mock(ServletResponse.class);
    HttpOriginFilter filter = new HttpOriginFilter();
    assertThat(GitAudit.httpRequest()).isFalse();
    filter.doFilter(
        api,
        response,
        (req, res) -> {
          assertThat(GitAudit.httpRequest()).isTrue();
          assertThat(GitAudit.httpService()).isNull();
          assertThat(GitAudit.service(ProjectPermission.ACCESS)).isNull();
          filter.doFilter(
              git,
              response,
              (inner, innerResponse) -> {
                assertThat(GitAudit.httpService()).isEqualTo(ProjectPermission.RUN_UPLOAD_PACK);
                assertThat(
                        GitAudit.matches(
                            "com.google.gerrit.httpd.GitOverHttpServlet$Resolver#open",
                            ProjectPermission.ACCESS))
                    .isTrue();
              });
          assertThat(GitAudit.httpRequest()).isTrue();
          assertThat(GitAudit.httpService()).isNull();
        });
    assertThat(GitAudit.httpRequest()).isFalse();
  }

  @Test
  public void ambiguousRoutesRemainUnclassified() throws Exception {
    HttpOriginFilter filter = new HttpOriginFilter();
    ServletResponse response = mock(ServletResponse.class);
    for (String path :
        new String[] {
          "/projects/x/%67it-upload-pack", "/projects/x/info/refs;v=1",
          "/projects/x/git-upload-pack/", "/other/path"
        }) {
      filter.doFilter(
          request("POST", path, null),
          response,
          (req, res) -> {
            assertThat(GitAudit.httpRequest()).isFalse();
          });
    }
  }

  @Test
  public void deferredMetadataUsesTheCapturedSnapshotAndOrigin() throws Exception {
    Path path = Files.createTempFile("audit-policy", ".config");
    Files.writeString(path, "[profile \"A\"]\n access = 192.0.2.0/24 READ\n");
    Catalogue catalogue = new Catalogue(path, 0);
    Catalogue.Snapshot snapshot = catalogue.snapshot();
    RepositoryPolicyAccess.Decision decision =
        new RepositoryPolicyAccess.Decision(
            Access.NONE,
            "test",
            Optional.of(Set.of("A")),
            snapshot,
            Optional.of(InetAddress.getByName("192.0.2.1")));
    assertThat(decision.access).isEqualTo(Access.NONE);
    Files.setLastModifiedTime(
        path, FileTime.fromMillis(Files.getLastModifiedTime(path).toMillis() + 5000));
    catalogue.reload();
    assertThat(catalogue.snapshot().generation()).isGreaterThan(snapshot.generation());
    assertThat(decision.classifications()).isEqualTo("A");
    assertThat(decision.generation()).isEqualTo(Long.toString(snapshot.generation()));
    assertThat(decision.address()).isEqualTo("192.0.2.1");
  }

  private static HttpServletRequest request(String method, String path, String service) {
    HttpServletRequest request = mock(HttpServletRequest.class);
    when(request.getMethod()).thenReturn(method);
    when(request.getRequestURI()).thenReturn(path);
    when(request.getParameter("service")).thenReturn(service);
    when(request.getRemoteAddr()).thenReturn("192.0.2.1");
    return request;
  }
}
