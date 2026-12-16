package com.pinpop.providerconcurrency.application.port.out;

import java.time.Duration;
import java.util.OptionalInt;
import java.util.UUID;

import com.pinpop.providerconcurrency.application.port.in.ProviderStage;

/**
 * Slot ledger shared by every Worker process. Each call is one short statement: no
 * connection or transaction is kept while a slot is held or while a provider call runs.
 * Expiry is judged only by the store's own clock; callers pass a duration, never an instant.
 */
public interface SharedStagePermitStore {

	/**
	 * Take one free slot among the first {@code capacity} slots of the stage.
	 *
	 * @return the slot number, or empty when every slot is held by a live lease
	 */
	OptionalInt tryAcquire(ProviderStage stage, int capacity, UUID holder, Duration lease);

	/**
	 * Return every slot of the stage still held by {@code holder}.
	 *
	 * @return the number of slots given back; zero means {@code holder} holds none now, either
	 *         because the lease expired and someone else took the slot, or because an earlier
	 *         return had already reached the store
	 */
	int release(ProviderStage stage, UUID holder);
}
