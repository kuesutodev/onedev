package io.onedev.server.product;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.onedev.server.model.Chat;
import io.onedev.server.model.ChatMessage;
import io.onedev.server.model.User;
import io.onedev.server.persistence.dao.Dao;

class ProductChatServiceTest {

	@Test
	void keepsAnonymousSessionChatRepliesInMemoryWithoutPersistingToDatabase() {
		var dao = mock(Dao.class);
		var service = new ProductChatService(dao);

		var anonymousChat = new Chat();
		anonymousChat.setId(service.nextAnonymousChatId());

		var request = new ChatMessage();
		request.setId(service.nextAnonymousChatMessageId());
		request.setChat(anonymousChat);
		request.setRequest(true);
		request.setContent("hello");
		anonymousChat.getMessages().add(request);

		service.sendRequest(null, request);

		verify(dao, never()).persist(any());
		assertEquals(2, anonymousChat.getMessages().size());
		var reply = List.copyOf(anonymousChat.getMessages()).get(1);
		assertNotNull(reply.getId());
		assertTrue(reply.isError());
	}

	@Test
	void persistsUnavailableReplyForAuthenticatedUserChats() {
		var dao = mock(Dao.class);
		var service = new ProductChatService(dao);

		var user = new User();
		user.setId(7L);
		user.setName("alice");

		var chat = new Chat();
		chat.setId(42L);
		chat.setUser(user);

		var request = new ChatMessage();
		request.setChat(chat);
		request.setRequest(true);
		request.setContent("hello");
		chat.getMessages().add(request);

		service.sendRequest(null, request);

		assertEquals(2, chat.getMessages().size());
		var reply = List.copyOf(chat.getMessages()).get(1);
		assertTrue(reply.isError());
		verify(dao).persist(reply);
	}

}
