/*
 * Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
 * SPDX-License-Identifier: Apache-2.0
 */

package com.googlesource.modules.tcauth;

import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.api.access.CoreOrPluginProjectPermission;
import com.google.gerrit.extensions.api.access.GlobalOrPluginPermission;
import com.google.gerrit.extensions.conditions.BooleanCondition;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.IdentifiedUser.ImpersonationPermissionMode;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.permissions.ChangePermission;
import com.google.gerrit.server.permissions.ChangePermissionOrLabel;
import com.google.gerrit.server.permissions.DefaultPermissionBackend;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.gerrit.server.permissions.PermissionBackendException;
import com.google.gerrit.server.permissions.ProjectPermission;
import com.google.gerrit.server.permissions.RefPermission;
import com.google.gerrit.server.query.change.ChangeData;
import com.google.inject.Inject;
import com.google.inject.Provider;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;

/** Restricts all project-scoped checks while leaving Gerrit's ACL decisions intact. */
public final class TcPermissionBackend extends PermissionBackend {
  private final DefaultPermissionBackend delegate;
  private final RepositoryPolicyAccess policy;
  private final Provider<CurrentUser> current;
  private final IdentifiedUser.GenericFactory users;

  @Inject
  TcPermissionBackend(
      DefaultPermissionBackend delegate,
      RepositoryPolicyAccess policy,
      Provider<CurrentUser> current,
      IdentifiedUser.GenericFactory users) {
    this.delegate = delegate;
    this.policy = policy;
    this.current = current;
    this.users = users;
  }

  @Override
  public WithUser currentUser() {
    CurrentUser subject;
    try {
      subject = current.get().getUserForPermission();
    } catch (RuntimeException e) {
      subject = null;
    }
    return new User(delegate.currentUser(), subject);
  }

  @Override
  public WithUser user(CurrentUser user) {
    return new User(delegate.user(user), user.getUserForPermission());
  }

  @Override
  public WithUser user(CurrentUser user, ImpersonationPermissionMode mode) {
    return new User(
        delegate.user(user, mode),
        mode == ImpersonationPermissionMode.REAL_USER ? user.getRealUser() : user);
  }

  @Override
  public WithUser exactUser(CurrentUser user) {
    return new User(delegate.exactUser(user), user);
  }

  @Override
  public WithUser absentUser(Account.Id id) {
    return new User(delegate.absentUser(id), users.create(id));
  }

  @Override
  public boolean usesDefaultCapabilities() {
    return delegate.usesDefaultCapabilities();
  }

  private static boolean allows(Access access, boolean read) {
    return access == Access.WRITE || (read && access == Access.READ);
  }

  private static boolean readProject(CoreOrPluginProjectPermission p) {
    return p == ProjectPermission.ACCESS
        || p == ProjectPermission.READ
        || p == ProjectPermission.RUN_UPLOAD_PACK
        || p == ProjectPermission.READ_CONFIG
        || p == ProjectPermission.READ_REFLOG;
  }

  private static boolean readRef(RefPermission p) {
    return p == RefPermission.READ
        || p == RefPermission.READ_CONFIG
        || p == RefPermission.READ_PRIVATE_CHANGES;
  }

  private static boolean readChange(ChangePermissionOrLabel p) {
    return p == ChangePermission.READ;
  }

  private static void require(boolean allowed) throws AuthException {
    if (!allowed) throw new AuthException("trade compliance policy denied access");
  }

  private class User extends WithUser {
    private final WithUser base;
    private final CurrentUser subject;

    User(WithUser base, CurrentUser subject) {
      this.base = base;
      this.subject = subject;
    }

    @Override
    public ForProject project(Project.NameKey project) {
      return new ProjectScope(base.project(project), project, subject);
    }

    @Override
    public void check(GlobalOrPluginPermission p) throws AuthException, PermissionBackendException {
      base.check(p);
    }

    @Override
    public <T extends GlobalOrPluginPermission> Set<T> test(Collection<T> p)
        throws PermissionBackendException {
      return base.test(p);
    }

    @Override
    public BooleanCondition testCond(GlobalOrPluginPermission p) {
      return base.testCond(p);
    }
  }

  private class ProjectScope extends ForProject {
    private final ForProject base;
    private final Project.NameKey project;
    private final CurrentUser subject;

    ProjectScope(ForProject base, Project.NameKey project, CurrentUser subject) {
      this.base = base;
      this.project = project;
      this.subject = subject;
    }

    Access access() {
      return policy.forCurrentRequest(project, subject);
    }

    @Override
    public String resourcePath() {
      return base.resourcePath();
    }

    @Override
    public ForRef ref(String ref) {
      return new RefScope(base.ref(ref), this);
    }

    @Override
    public void check(CoreOrPluginProjectPermission p)
        throws AuthException, PermissionBackendException {
      RepositoryPolicyAccess.Decision decision = policy.decision(project, subject);
      Access a = decision.access;
      if (!allows(a, readProject(p)) && p instanceof ProjectPermission) {
        String frame = GitAudit.service((ProjectPermission) p);
        if (frame != null) {
          base.check(p);
          GitAudit.denied(frame, (ProjectPermission) p, project, subject, decision);
        }
      }
      require(allows(a, readProject(p)));
      base.check(p);
    }

    @Override
    public <T extends CoreOrPluginProjectPermission> Set<T> test(Collection<T> p)
        throws PermissionBackendException {
      RepositoryPolicyAccess.Decision decision = policy.decision(project, subject);
      Access a = decision.access;
      Set<T> permitted = base.test(p);
      for (T permission : permitted) {
        if (!allows(a, readProject(permission)) && permission instanceof ProjectPermission) {
          String frame = GitAudit.service((ProjectPermission) permission);
          if (frame != null)
            GitAudit.denied(frame, (ProjectPermission) permission, project, subject, decision);
        }
      }
      return permitted.stream().filter(x -> allows(a, readProject(x))).collect(Collectors.toSet());
    }

    @Override
    public BooleanCondition testCond(CoreOrPluginProjectPermission p) {
      return BooleanCondition.and(allows(access(), readProject(p)), base.testCond(p));
    }

    @Override
    public Collection<Ref> filter(Collection<Ref> refs, Repository repo, RefFilterOptions opts)
        throws PermissionBackendException {
      return allows(access(), true) ? base.filter(refs, repo, opts) : Collections.emptyList();
    }
  }

  private class RefScope extends ForRef {
    private final ForRef base;
    private final ProjectScope project;

    RefScope(ForRef base, ProjectScope project) {
      this.base = base;
      this.project = project;
    }

    @Override
    public String resourcePath() {
      return base.resourcePath();
    }

    @Override
    public ForChange change(ChangeData cd) {
      return new ChangeScope(base.change(cd), project);
    }

    @Override
    public ForChange change(ChangeNotes notes) {
      return new ChangeScope(base.change(notes), project);
    }

    @Override
    public ForChange changeToBeCreated(boolean isOwner) {
      return new ChangeScope(base.changeToBeCreated(isOwner), project);
    }

    @Override
    public void check(RefPermission p) throws AuthException, PermissionBackendException {
      require(allows(project.access(), readRef(p)));
      base.check(p);
    }

    @Override
    public Set<RefPermission> test(Collection<RefPermission> p) throws PermissionBackendException {
      Access a = project.access();
      return base.test(p).stream().filter(x -> allows(a, readRef(x))).collect(Collectors.toSet());
    }

    @Override
    public BooleanCondition testCond(RefPermission p) {
      return BooleanCondition.and(allows(project.access(), readRef(p)), base.testCond(p));
    }
  }

  private class ChangeScope extends ForChange {
    private final ForChange base;
    private final ProjectScope project;

    ChangeScope(ForChange base, ProjectScope project) {
      this.base = base;
      this.project = project;
    }

    @Override
    public String resourcePath() {
      return base.resourcePath();
    }

    @Override
    public void check(ChangePermissionOrLabel p) throws AuthException, PermissionBackendException {
      require(allows(project.access(), readChange(p)));
      base.check(p);
    }

    @Override
    public <T extends ChangePermissionOrLabel> Set<T> test(Collection<T> p)
        throws PermissionBackendException {
      Access a = project.access();
      return base.test(p).stream()
          .filter(x -> allows(a, readChange(x)))
          .collect(Collectors.toSet());
    }

    @Override
    public BooleanCondition testCond(ChangePermissionOrLabel p) {
      return BooleanCondition.and(allows(project.access(), readChange(p)), base.testCond(p));
    }
  }
}
