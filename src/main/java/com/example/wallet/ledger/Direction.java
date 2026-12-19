package com.example.wallet.ledger;

/** Which entries to list, by the range of their amounts in centavos. */
enum Direction {

	IN(1, Long.MAX_VALUE), OUT(Long.MIN_VALUE, -1), BOTH(Long.MIN_VALUE, Long.MAX_VALUE);

	private final long least;

	private final long most;

	Direction(long least, long most) {
		this.least = least;
		this.most = most;
	}

	long least() {
		return this.least;
	}

	long most() {
		return this.most;
	}

}
