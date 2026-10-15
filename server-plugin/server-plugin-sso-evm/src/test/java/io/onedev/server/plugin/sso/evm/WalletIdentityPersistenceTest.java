package io.onedev.server.plugin.sso.evm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.id.IdentifierGenerator;
import org.hibernate.mapping.SimpleValue;
import org.junit.jupiter.api.Test;

import io.onedev.commons.utils.ClassUtils;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.persistence.PrefixedNamingStrategy;

class WalletIdentityPersistenceTest {

	@Test
	void roundTripsWalletOwnershipConnectorConfigurationAndCustomProfiles() {
		var registry = new StandardServiceRegistryBuilder()
				.applySetting("hibernate.connection.url", "jdbc:hsqldb:mem:" + UUID.randomUUID())
				.applySetting("hibernate.connection.username", "sa")
				.applySetting("hibernate.cache.use_second_level_cache", false)
				.applySetting("jakarta.persistence.validation.mode", "none")
				.applySetting("hibernate.hbm2ddl.auto", "create-drop")
				.applySetting("hibernate.hbm2ddl.halt_on_error", true).build();
		try {
			var sources = new MetadataSources(registry);
			ClassUtils.findImplementations(AbstractEntity.class, AbstractEntity.class)
					.forEach(sources::addAnnotatedClass);
			var metadata = sources.getMetadataBuilder()
					.applyPhysicalNamingStrategy(new PrefixedNamingStrategy("o_")).build();
			var ids = new AtomicLong(100);
			// Exercise real mappings without requiring the running cluster's ID allocator.
			for (var type : new Class<?>[] {User.class, SsoProvider.class, SsoAccount.class}) {
				((SimpleValue) metadata.getEntityBinding(type.getName()).getIdentifier())
						.setCustomIdGeneratorCreator(context ->
								(IdentifierGenerator) (session, object) -> ids.incrementAndGet());
			}
			try (var factory = metadata.buildSessionFactory(); var session = factory.openSession()) {
				var transaction = session.beginTransaction();
				var user = new User();
				user.setName("wallet-user");
				user.setFullName("Wallet Nickname");
				user.setTwitterHandle("@wallet");
				user.setDiscordName("wallet#1234");
				user.setGithubUsername("wallet-dev");
				session.persist(user);
				var connector = new EvmConnector();
				connector.setAllowedChainIds("1,137");
				connector.setNonceExpirationSeconds(120);
				connector.setDisablePasswordLogin(true);
				var provider = new SsoProvider();
				provider.setName("Wallet");
				provider.setConnector(connector);
				session.persist(provider);
				var account = new SsoAccount();
				account.setUser(user);
				account.setProvider(provider);
				account.setSubject("0x7E5F4552091A69125d5DfCb7b8C2659029395Bdf");
				session.persist(account);
				transaction.commit();
				session.clear();

				var restored = session.find(SsoAccount.class, account.getId());
				assertEquals(account.getSubject(), restored.getSubject());
				assertEquals(user.getId(), restored.getUser().getId());
				assertEquals("Wallet Nickname", restored.getUser().getFullName());
				assertEquals("@wallet", restored.getUser().getTwitterHandle());
				assertEquals("wallet#1234", restored.getUser().getDiscordName());
				assertEquals("wallet-dev", restored.getUser().getGithubUsername());
				var restoredConnector = (EvmConnector) restored.getProvider().getConnector();
				assertEquals("1,137", restoredConnector.getAllowedChainIds());
				assertEquals(120, restoredConnector.getNonceExpirationSeconds());
				assertTrue(restoredConnector.isPasswordAuthenticationDisabled());
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}
}
