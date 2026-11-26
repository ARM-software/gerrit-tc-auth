/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.server.config.AllProjectsName;
import com.google.gerrit.entities.CachedProjectConfig;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import org.junit.Test;

public class NotificationCaptureTest {
  private static final String FIRST =
      "[profile \"A\"]\n access = 0.0.0.0/0 WRITE\n"
          + "[notification \"A\"]\n webhook = FULL https://example.org/events\n";
  private static final String SECOND =
      "[profile \"A\"]\n access = 0.0.0.0/0 WRITE\n"
          + "[notification \"A\"]\n webhook = DENY https://example.org/events\n";

  @Test
  public void capturedDestinationAndDisclosureSurviveReload() throws Exception {
    Path file = Files.createTempFile("tc-notification", ".config");
    Files.writeString(file, FIRST);
    Catalogue catalogue = new Catalogue(file, 0);
    AllProjectsName project = new AllProjectsName("All-Projects");
    PluginConfig config = mock(PluginConfig.class);
    ProjectCache cache = mock(ProjectCache.class);
    ProjectState state = mock(ProjectState.class);
    CachedProjectConfig cachedConfig = mock(CachedProjectConfig.class);
    when(state.getConfig()).thenReturn(cachedConfig);
    when(cache.get(project)).thenReturn(Optional.of(state));
    when(state.getPluginConfig("trade-compliance")).thenReturn(config);
    when(config.getStringList("classification")).thenReturn(new String[] {"A"});
    when(config.getStringList("removeInheritedClassification")).thenReturn(new String[0]);
    NotificationAccess access =
        new NotificationAccess(new ClassificationResolver(cache, project), catalogue);
    String destination = "https://EXAMPLE.org:443/events";
    NotificationAccess.Decision captured = access.forProject(project, Channel.WEBHOOK, destination);
    assertThat(captured.disclosure()).isEqualTo(Disclosure.FULL);
    assertThat(captured.destination()).isEqualTo(destination);

    long mtime = Files.getLastModifiedTime(file).toMillis();
    Files.writeString(file, "[profile \"A\"]\n invalid = true\n");
    Files.setLastModifiedTime(file, FileTime.fromMillis(mtime + 2000));
    catalogue.reload();
    assertThat(access.forProject(project, Channel.WEBHOOK, destination)).isEqualTo(captured);

    Files.writeString(file, SECOND);
    Files.setLastModifiedTime(file, FileTime.fromMillis(mtime + 4000));
    catalogue.reload();
    NotificationAccess.Decision current = access.forProject(project, Channel.WEBHOOK, destination);
    assertThat(current.disclosure()).isEqualTo(Disclosure.DENY);
    assertThat(current.generation()).isGreaterThan(captured.generation());
    assertThat(captured.disclosure()).isEqualTo(Disclosure.FULL);
    assertThat(captured.destination()).isEqualTo(destination);
    assertThat(
            access.forProject(project, Channel.WEBHOOK, "https://example.org/other").disclosure())
        .isEqualTo(Disclosure.METADATA_ONLY);
    assertThat(
            access
                .forProject(project, Channel.WEBHOOK, "https://user@example.org/events")
                .disclosure())
        .isEqualTo(Disclosure.DENY);
    assertThat(
            access
                .forProject(project, Channel.WEBHOOK, "https://example.org/a/%2e%2e/events")
                .disclosure())
        .isEqualTo(Disclosure.DENY);

    setProjectState(cache, project, "unknown");
    assertThat(access.forProject(project, Channel.SLACK, null).disclosure())
        .isEqualTo(Disclosure.DENY);
    setProjectState(cache, project, "");
    assertThat(access.forProject(project, Channel.EMAIL, null).disclosure())
        .isEqualTo(Disclosure.DENY);
    setProjectState(cache, project);
    assertThat(access.forProject(project, Channel.EMAIL, null).disclosure())
        .isEqualTo(Disclosure.FULL);
  }

  private static void setProjectState(ProjectCache cache, AllProjectsName project, String... ids) {
    ProjectState state = mock(ProjectState.class);
    CachedProjectConfig cachedConfig = mock(CachedProjectConfig.class);
    when(state.getConfig()).thenReturn(cachedConfig);
    PluginConfig config = mock(PluginConfig.class);
    when(cache.get(project)).thenReturn(Optional.of(state));
    when(state.getPluginConfig("trade-compliance")).thenReturn(config);
    when(config.getStringList("classification")).thenReturn(ids);
    when(config.getStringList("removeInheritedClassification")).thenReturn(new String[0]);
  }
}
