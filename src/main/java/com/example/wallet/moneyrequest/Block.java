package com.example.wallet.moneyrequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Someone does not want requests for money from another person. It works in this direction only. */
@Entity
@Table(name = "blocked_people")
class Block {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	private UUID blockerId;

	private UUID blockedId;

	private Instant createdAt;

	protected Block() {
	}

	Block(UUID blockerId, UUID blockedId) {
		this.blockerId = blockerId;
		this.blockedId = blockedId;
		this.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
	}

	UUID getId() {
		return this.id;
	}

	Instant getCreatedAt() {
		return this.createdAt;
	}

}
