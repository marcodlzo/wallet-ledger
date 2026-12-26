package com.example.wallet.moneyrequest;

import java.time.Instant;
import java.util.UUID;

import com.example.wallet.user.UserService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class BlockService {

	private final BlockRepository blocks;

	private final MoneyRequestRepository requests;

	private final UserService users;

	BlockService(BlockRepository blocks, MoneyRequestRepository requests, UserService users) {
		this.blocks = blocks;
		this.requests = requests;
		this.users = users;
	}

	/**
	 * Blocks the person who made this request, and declines what they still ask for. The request can be closed:
	 * otherwise someone who always cancels at once could never be blocked. Doing it twice is fine, because the
	 * first reply may have been lost.
	 */
	@Transactional
	public void blockRequesterOf(UUID userId, UUID requestId) {
		UUID requesterId = this.requests.findReceived(requestId, userId)
			.orElseThrow(() -> new MoneyRequestNotFoundException(requestId))
			.getRequesterId();
		// A new request takes the same lock. It is either saved before this and declined here, or finds the block.
		this.users.lock(userId);
		if (!this.blocks.existsByBlockerIdAndBlockedId(userId, requesterId)) {
			this.blocks.save(new Block(userId, requesterId));
		}
		this.requests.declineAllOpen(userId, requesterId, Instant.now());
	}

}
