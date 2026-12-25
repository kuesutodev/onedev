package io.onedev.server.product;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;

import org.apache.shiro.subject.Subject;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.PersonIdent;
import org.junit.jupiter.api.Test;

import io.onedev.server.git.service.GitService;
import io.onedev.server.model.Project;
import io.onedev.server.model.PullRequest;
import io.onedev.server.model.User;
import io.onedev.server.model.support.pullrequest.AutoMerge;
import io.onedev.server.model.support.pullrequest.MergePreview;
import io.onedev.server.model.support.pullrequest.MergeStrategy;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.PendingSuggestionApplyService;
import io.onedev.server.service.ProjectService;
import io.onedev.server.service.PullRequestChangeService;
import io.onedev.server.workspace.WorkspaceService;

class ProductPullRequestServiceTest {

	@Test
	void enforcesCallerSubjectScopeRatherThanOwnerFullSubjectOnPostMergeBranchDeletion() throws Exception {
		var callerSubject = mock(Subject.class);
		var ownerFullSubject = mock(Subject.class);
		var user = mock(User.class);
		when(user.asSubject()).thenReturn(ownerFullSubject);
		when(user.asPerson()).thenReturn(new PersonIdent("alice", "alice@example.com"));
		when(user.getName()).thenReturn("alice");

		var targetProject = mock(Project.class);
		var sourceProject = mock(Project.class);
		when(targetProject.findDeleteBranchAfterPullRequestMerge()).thenReturn(true);

		var commitHash = "1111111111111111111111111111111111111111";
		var commitId = ObjectId.fromString(commitHash);
		var landingId = ObjectId.fromString("2222222222222222222222222222222222222222");

		var preview = mock(MergePreview.class);
		when(preview.getMergeCommitHash()).thenReturn(commitHash);
		when(preview.getLandingCommitId()).thenReturn(landingId);
		when(preview.getHeadCommitId()).thenReturn(commitId);
		when(preview.getMergeStrategy()).thenReturn(MergeStrategy.CREATE_MERGE_COMMIT);
		when(preview.isUpToDate(any())).thenReturn(true);

		var request = mock(PullRequest.class);
		when(request.getId()).thenReturn(42L);
		when(request.getProject()).thenReturn(targetProject);
		when(request.getTargetProject()).thenReturn(targetProject);
		when(request.getSourceProject()).thenReturn(sourceProject);
		when(request.getSourceBranch()).thenReturn("feature/scoped");
		when(request.getTargetRef()).thenReturn("refs/heads/main");
		when(request.isOpen()).thenReturn(true);
		when(request.getMergePreview()).thenReturn(preview);
		when(request.getAutoMerge()).thenReturn(new AutoMerge());

		var gitService = mock(GitService.class);
		when(gitService.materializeMergePreview(eq(targetProject), any(), eq(commitId), eq(landingId),
				eq(landingId), eq(commitId), any(), any())).thenReturn(commitId);

		var projectService = mock(ProjectService.class);
		var changeService = mock(PullRequestChangeService.class);
		var pendingSuggestionApplyService = mock(PendingSuggestionApplyService.class);
		var workspaceService = mock(WorkspaceService.class);
		when(workspaceService.count(sourceProject, "feature/scoped")).thenReturn(0);

		var transactionService = mock(TransactionService.class);
		doAnswer(invocation -> {
			Runnable runnable = invocation.getArgument(0);
			runnable.run();
			return null;
		}).when(transactionService).run(any(Runnable.class));

		var service = new ProductPullRequestService() {
			private static final long serialVersionUID = 1L;

			@Override
			public PullRequest load(Long entityId) {
				return request;
			}

			@Override
			public void lockForUpdate(PullRequest pullRequest) {
			}
		};
		injectField(service, "gitService", gitService);
		injectField(service, "projectService", projectService);
		injectField(service, "changeService", changeService);
		injectField(service, "pendingSuggestionApplyService", pendingSuggestionApplyService);
		injectField(service, "workspaceService", workspaceService);
		injectField(service, "transactionService", transactionService);

		try (var security = mockStatic(SecurityUtils.class)) {
			security.when(() -> SecurityUtils.getUser(callerSubject)).thenReturn(user);
			security.when(() -> SecurityUtils.canWriteCode(callerSubject, targetProject)).thenReturn(true);
			// Owner personally has delete-branch on sourceProject, but the scoped caller token does NOT.
			security.when(() -> SecurityUtils.canDeleteBranch(ownerFullSubject, sourceProject, "feature/scoped"))
					.thenReturn(true);
			security.when(() -> SecurityUtils.canDeleteBranch(callerSubject, sourceProject, "feature/scoped"))
					.thenReturn(false);

			service.merge(callerSubject, request, "Merge PR #42", null, null);
			verify(gitService).updateRef(targetProject, "refs/heads/main", commitId, landingId);
			verify(projectService, never()).deleteBranch(sourceProject, "feature/scoped");

			// When callerSubject itself is authorized on sourceProject, post-merge branch deletion proceeds.
			security.when(() -> SecurityUtils.canDeleteBranch(callerSubject, sourceProject, "feature/scoped"))
					.thenReturn(true);
			service.merge(callerSubject, request, "Merge PR #42", null, null);
			verify(projectService).deleteBranch(sourceProject, "feature/scoped");
		}
	}

	private static void injectField(Object target, String fieldName, Object value) throws Exception {
		Field field = ProductPullRequestService.class.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}

}
