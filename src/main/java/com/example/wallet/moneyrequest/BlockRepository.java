package com.example.wallet.moneyrequest;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

interface BlockRepository extends JpaRepository<Block, UUID> {

	boolean existsByBlockerIdAndBlockedId(UUID blockerId, UUID blockedId);

}
