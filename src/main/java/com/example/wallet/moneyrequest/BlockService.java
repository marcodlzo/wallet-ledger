package com.example.wallet.moneyrequest;

import java.time.Instant;
import java.util.List;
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

	List<BlockedPerson> listBlockedBy(UUID userId) {
		return this.blocks.findAllBy(userId)
			.stream()
			.map((row) -> new BlockedPerson(row.block().getId(), row.person().maskedName(), row.block().getCreatedAt()))
			.toList();
	}

	/** Says nothing if there is no such block, because it may have ended before a lost reply. */
	@Transactional
	public void unblock(UUID userId, UUID blockId) {
		this.blocks.delete(blockId, userId);
	}

	/**
	 * @param id of the block, not of the person
	 * @param person masked name
	 */
	record BlockedPerson(UUID id, String person, Instant blockedAt) {
	}

}
