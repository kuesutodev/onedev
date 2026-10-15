package io.onedev.server.product;

import jakarta.inject.Singleton;

import org.apache.wicket.protocol.ws.api.IWebSocketConnection;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.job.JobTerminalService;
import io.onedev.server.model.Build;

/** Keeps job cleanup available in the product build without subscription terminal support. */
@Singleton
public class ProductJobTerminalService implements JobTerminalService {

	private ExplicitException unavailable() {
		return new ExplicitException("Job terminals are not available in this package build");
	}

	@Override
	public String getTerminalUrl(Build build) {
		throw unavailable();
	}

	@Override
	public void onOpen(IWebSocketConnection connection, Build build) {
		throw unavailable();
	}

	@Override
	public void onClose(IWebSocketConnection connection) {
		// No terminal sessions are created by this implementation.
	}

	@Override
	public void onResized(IWebSocketConnection connection, int rows, int cols) {
		throw unavailable();
	}

	@Override
	public void writeToStdin(IWebSocketConnection connection, String data) {
		throw unavailable();
	}

	@Override
	public void terminateShells(Long buildId) {
		// Called for all finished jobs, including those without a terminal.
	}
}
