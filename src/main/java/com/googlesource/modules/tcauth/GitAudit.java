/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.common.flogger.FluentLogger;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.logging.TraceContext;
import com.google.gerrit.server.permissions.ProjectPermission;
import java.util.List;
import java.util.stream.Collectors;

/** Identifies terminal service permission checks in Gerrit 3.14.5. */
public final class GitAudit {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final ThreadLocal<ProjectPermission> HTTP_SERVICE = new ThreadLocal<>();
  private static final ThreadLocal<Boolean> HTTP_REQUEST = new ThreadLocal<>();

  static boolean httpRequest() {
    return HTTP_REQUEST.get() != null;
  }

  static void setHttpRequest(boolean present) {
    if (present) HTTP_REQUEST.set(true);
    else HTTP_REQUEST.remove();
  }

  static void setHttpService(ProjectPermission permission) {
    if (permission == null) HTTP_SERVICE.remove();
    else HTTP_SERVICE.set(permission);
  }

  static ProjectPermission httpService() {
    return HTTP_SERVICE.get();
  }

  static String service(ProjectPermission permission) {
    if (httpRequest() && HTTP_SERVICE.get() == null) return null;
    if (permission != ProjectPermission.ACCESS
        && permission != ProjectPermission.RUN_UPLOAD_PACK
        && permission != ProjectPermission.RUN_RECEIVE_PACK) return null;
    List<String> frames =
        StackWalker.getInstance()
            .walk(
                stream ->
                    stream
                        .map(f -> f.getClassName() + "#" + f.getMethodName())
                        .collect(Collectors.toList()));
    if (permission == ProjectPermission.ACCESS
        && sshLookupService(Thread.currentThread().getName(), frames) != null) {
      return "com.google.gerrit.server.args4j.ProjectHandler#parseArguments";
    }
    return frames.stream().filter(f -> matches(f, permission)).findFirst().orElse(null);
  }

  public static ProjectPermission sshLookupService(String threadName, List<String> frames) {
    if (!frames.contains("com.google.gerrit.server.args4j.ProjectHandler#parseArguments")
        || !frames.contains("com.google.gerrit.sshd.AbstractGitCommand$1#executeParseCommand"))
      return null;
    if (threadName.startsWith("SSH git-upload-pack ")) return ProjectPermission.RUN_UPLOAD_PACK;
    if (threadName.startsWith("SSH git-receive-pack ")) return ProjectPermission.RUN_RECEIVE_PACK;
    return null;
  }

  public static String safeField(String value) {
    StringBuilder safe = new StringBuilder();
    value.codePoints().forEach(c -> safe.appendCodePoint(Character.isISOControl(c) ? '?' : c));
    return safe.toString();
  }

  public static boolean matches(String frame, ProjectPermission permission) {
    if (permission == ProjectPermission.ACCESS) {
      return HTTP_SERVICE.get() != null
          && frame.equals("com.google.gerrit.httpd.GitOverHttpServlet$Resolver#open");
    }
    if (permission == ProjectPermission.RUN_UPLOAD_PACK) {
      return frame.equals("com.google.gerrit.httpd.GitOverHttpServlet$UploadFilter#doFilter")
          || frame.equals("com.google.gerrit.sshd.commands.Upload#runImpl");
    }
    if (permission == ProjectPermission.RUN_RECEIVE_PACK) {
      return frame.equals("com.google.gerrit.httpd.GitOverHttpServlet$ReceiveFilter#doFilter")
          || frame.equals("com.google.gerrit.sshd.commands.Receive#runImpl");
    }
    return false;
  }

  static void denied(
      String frame,
      ProjectPermission permission,
      Project.NameKey project,
      CurrentUser user,
      RepositoryPolicyAccess.Decision decision) {
    if (permission == ProjectPermission.ACCESS) {
      permission =
          frame.contains(".httpd.")
              ? HTTP_SERVICE.get()
              : sshLookupService(
                  Thread.currentThread().getName(),
                  StackWalker.getInstance()
                      .walk(
                          stream ->
                              stream
                                  .map(f -> f.getClassName() + "#" + f.getMethodName())
                                  .collect(Collectors.toList())));
    }
    String transport = frame.contains(".httpd.") ? "http" : "ssh";
    String service =
        permission == ProjectPermission.RUN_UPLOAD_PACK ? "git-upload-pack" : "git-receive-pack";
    String account =
        user != null && user.isIdentifiedUser()
            ? user.getAccountId().toString()
            : "anonymous-or-unavailable";
    String traces =
        TraceContext.getTraceIds().isEmpty()
            ? "unavailable"
            : String.join(",", new java.util.TreeSet<>(TraceContext.getTraceIds()));
    logger.atWarning().log(
        "outcome=policy_denied trace=%s transport=%s service=%s project=%s account=%s client_ip=%s required=%s effective=%s reason=%s classifications=%s generation=%s",
        safeField(traces),
        transport,
        service,
        safeField(project.get()),
        account,
        decision.address(),
        permission == ProjectPermission.RUN_UPLOAD_PACK ? "READ" : "WRITE",
        decision.access,
        decision.reason,
        safeField(decision.classifications()),
        decision.generation());
  }
}
