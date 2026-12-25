package io.onedev.server.product;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Set;

import org.junit.jupiter.api.Test;

import io.onedev.server.ServerConfig;

class ProductClusterServiceTest {

	@Test
	void bindsHazelcastStrictlyToLoopbackWithRandomCredentialClusterName() {
		var serverConfig = mock(ServerConfig.class);
		when(serverConfig.getClusterIp()).thenReturn("0.0.0.0");
		when(serverConfig.getClusterPort()).thenReturn(5710);

		var first = new ProductClusterService(serverConfig);
		var second = new ProductClusterService(serverConfig);
		var config = first.buildHazelcastConfig();

		assertEquals("gsg-onedev-" + first.getCredential(), config.getClusterName());
		assertNotEquals("gsg-onedev-5710", config.getClusterName());
		assertNotEquals(config.getClusterName(), second.buildHazelcastConfig().getClusterName());
		assertEquals("false", config.getProperty("hazelcast.socket.bind.any"));
		assertEquals("false", config.getProperty("hazelcast.phone.home.enabled"));

		var network = config.getNetworkConfig();
		assertEquals("127.0.0.1", network.getPublicAddress());
		assertEquals(5710, network.getPort());
		assertFalse(network.isPortAutoIncrement());
		assertTrue(network.getInterfaces().isEnabled());
		assertEquals(Set.of("127.0.0.1"), Set.copyOf(network.getInterfaces().getInterfaces()));
		assertFalse(network.getRestApiConfig().isEnabled());
		assertFalse(network.getMemcacheProtocolConfig().isEnabled());
		assertFalse(network.getJoin().getAutoDetectionConfig().isEnabled());
		assertFalse(network.getJoin().getMulticastConfig().isEnabled());
		assertFalse(network.getJoin().getTcpIpConfig().isEnabled());
	}

}
