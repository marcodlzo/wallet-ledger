package com.example.wallet.moneyrequest;

import java.util.List;
import java.util.UUID;

import com.example.wallet.moneyrequest.BlockService.BlockedPerson;
import com.example.wallet.security.CurrentUserId;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A block starts from a request for money, see {@link MoneyRequestController}. */
@RestController
@RequestMapping("/api/blocked-people")
class BlockController {

	private final BlockService blocks;

	BlockController(BlockService blocks) {
		this.blocks = blocks;
	}

	@GetMapping
	List<BlockedPerson> list(@CurrentUserId UUID userId) {
		return this.blocks.listBlockedBy(userId);
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unblock(@CurrentUserId UUID userId, @PathVariable UUID id) {
		this.blocks.unblock(userId, id);
	}

}
