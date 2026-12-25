package io.onedev.server.service.impl;

import java.util.List;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import org.apache.shiro.util.ThreadContext;
import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.sso.SsoAccountHelper;
import io.onedev.server.persistence.annotation.Sessional;
import io.onedev.server.persistence.annotation.Transactional;
import io.onedev.server.persistence.dao.EntityCriteria;
import io.onedev.server.persistence.dao.Order;
import io.onedev.server.persistence.dao.Restrictions;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.service.UserService;

@Singleton
public class DefaultSsoProviderService extends BaseEntityService<SsoProvider> implements SsoProviderService {

	@Inject
	private UserService userService;

	@Transactional
	@Override
	public void createOrUpdate(SsoProvider ssoProvider) {
		if (ssoProvider.getConnector().isWalletConnector())
			ssoProvider.getConnector().validateConfiguration();

		boolean targetDisablesPassword = ssoProvider.getConnector().isWalletConnector()
				&& ssoProvider.getConnector().isPasswordAuthenticationDisabled();
		if (targetDisablesPassword || dao != null) {
			List<SsoProvider> existing = dao != null ? query() : List.of();
			boolean anyDisablesPassword = targetDisablesPassword || existing.stream()
					.filter(p -> !p.equals(ssoProvider))
					.anyMatch(p -> p.getConnector().isWalletConnector()
							&& p.getConnector().isPasswordAuthenticationDisabled());
			if (anyDisablesPassword) {
				User currentActor = getCurrentActorSafely();
				List<User> allUsers = userService != null ? userService.query() : List.of();
				SsoAccountHelper.ensureAdminWalletAccessPreserved(
						ssoProvider, existing, currentActor, allUsers);
			}
		}

		dao.persist(ssoProvider);
	}

	@Transactional
	@Override
	public void delete(SsoProvider provider) {
		if (SsoAccountHelper.wouldLeaveAdministratorWithoutWallet(provider)) {
			throw new ExplicitException(
					"Cannot delete SSO provider because it holds the last permitted linked wallet of an administrator");
		}
		if (dao != null) {
			List<SsoProvider> remaining = query().stream()
					.filter(p -> !p.equals(provider))
					.toList();
			List<User> allUsers = userService != null ? userService.query() : List.of();
			SsoAccountHelper.ensureRemainingProvidersPreserveAdminWallet(remaining, allUsers);
		}
		super.delete(provider);
	}

	@Nullable
	private User getCurrentActorSafely() {
		if (ThreadContext.getSubject() == null || SecurityUtils.isAnonymous() || SecurityUtils.isSystem())
			return null;
		return SecurityUtils.getUser();
	}
	
	@Sessional
    @Override
    public SsoProvider find(String name) {
		var criteria = EntityCriteria.of(SsoProvider.class);
		criteria.add(Restrictions.eq(SsoProvider.PROP_NAME, name));
		return dao.find(criteria);
    }

	@Sessional
	public List<SsoProvider> query() {
		var criteria = EntityCriteria.of(SsoProvider.class);
		criteria.addOrder(Order.asc(SsoProvider.PROP_NAME));
		criteria.setCacheable(true);
		return query(criteria);
	}
	
}
