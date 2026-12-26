package com.example.wallet.moneyrequest;

import java.util.List;
import java.util.UUID;

import com.example.wallet.user.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface BlockRepository extends JpaRepository<Block, UUID> {

	boolean existsByBlockerIdAndBlockedId(UUID blockerId, UUID blockedId);

	@Query("""
			select b, u from Block b join User u on u.id = b.blockedId
			where b.blockerId = :blockerId
			order by b.createdAt desc
			""")
	List<BlockAndPerson> findAllBy(UUID blockerId);

	/** Not deleteById, which would also end the block of someone else. */
	@Modifying
	@Query("delete from Block b where b.id = :id and b.blockerId = :blockerId")
	void delete(UUID id, UUID blockerId);

	/** @param person who was blocked */
	record BlockAndPerson(Block block, User person) {
	}

}
