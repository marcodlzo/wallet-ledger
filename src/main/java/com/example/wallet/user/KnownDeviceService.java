package com.example.wallet.user;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.example.wallet.security.Sha256;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recognizes devices on which a user logged in before. Being known lets nobody in: it only gives
 * a device its own login attempts, so strangers can't use them up.
 */
@Service
class KnownDeviceService {

	private static final Log logger = LogFactory.getLog(KnownDeviceService.class);

	private static final int TOKEN_BYTES = 32;

	private static final Duration KEPT_UNUSED = Duration.ofDays(90);

	private final SecureRandom random = new SecureRandom();

	private final KnownDeviceRepository devices;

	KnownDeviceService(KnownDeviceRepository devices) {
		this.devices = devices;
	}

	/** Ignores tokens that are invented, forgotten, or belong to someone else who uses the same device. */
	@Transactional(readOnly = true)
	public Optional<Device> find(String mobileNumber, List<String> tokens) {
		if (tokens.isEmpty()) {
			return Optional.empty();
		}
		Map<String, String> tokensByHash = tokens.stream()
			.collect(Collectors.toMap(Sha256::hex, Function.identity(), (first, same) -> first));
		return this.devices.findByMobileNumber(mobileNumber, tokensByHash.keySet(), Limit.of(1))
			.map((device) -> new Device(device.getId(), tokensByHash.get(device.getTokenHash())));
	}

	/** Returns false if the device was forgotten while its password was being checked. */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean use(Device device) {
		return this.devices.use(device.id(), Instant.now()) == 1;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Device add(UUID userId) {
		byte[] bytes = new byte[TOKEN_BYTES];
		this.random.nextBytes(bytes);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		KnownDevice saved = this.devices.save(new KnownDevice(userId, Sha256.hex(token)));
		return new Device(saved.getId(), token);
	}

	/** Keeps the device that is in use now: it may be the same one, with an older login. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void forgetDeviceOf(UUID userId, UUID sessionId, UUID currentSessionId) {
		this.devices.deleteOfSession(userId, sessionId, currentSessionId);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void forgetOthers(UUID userId, UUID currentSessionId) {
		this.devices.deleteOthers(userId, currentSessionId);
	}

	/** The tokens would otherwise work forever, also those on devices that were sold or thrown away. */
	@Scheduled(cron = "0 5 3 * * *", zone = "Asia/Manila")
	@Transactional
	public void forgetUnused() {
		int deleted = this.devices.deleteUnusedSince(Instant.now().minus(KEPT_UNUSED));
		logger.info("Forgot " + deleted + " unused devices");
	}

	record Device(UUID id, String token) {
	}

}
