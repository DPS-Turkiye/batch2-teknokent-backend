package com.dps.teknokent.service;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@ExtendWith(MockitoExtension.class)
class StoredObjectCleanupTest {

	@Mock
	private ObjectStorage objectStorage;
	@InjectMocks
	private StoredObjectCleanup cleanup;

	@AfterEach
	void endTransaction() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	@Test
	void outsideATransactionADeletedRowsObjectGoesAtOnceAndANewOneStays() {
		cleanup.deleteAfterCommit("a.png");
		cleanup.deleteIfRolledBack("b.png");

		verify(objectStorage).delete("a.png");
		verify(objectStorage, never()).delete("b.png");
	}

	@Test
	void aDeletedRowsObjectGoesOnlyOnceTheTransactionHasCommitted() {
		TransactionSynchronizationManager.initSynchronization();

		cleanup.deleteAfterCommit("a.png");
		verify(objectStorage, never()).delete("a.png");

		TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
		verify(objectStorage).delete("a.png");
	}

	@Test
	void aNewObjectGoesAgainOnlyWhenTheTransactionRollsBack() {
		TransactionSynchronizationManager.initSynchronization();

		cleanup.deleteIfRolledBack("b.png");
		TransactionSynchronizationManager.getSynchronizations()
				.forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED));
		verify(objectStorage, never()).delete("b.png");

		TransactionSynchronizationManager.getSynchronizations()
				.forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
		verify(objectStorage).delete("b.png");
	}

	@Test
	void aStorageFailureIsLoggedNotThrown() {
		doThrow(new IllegalStateException("S3 down")).when(objectStorage).delete("a.png");

		cleanup.deleteAfterCommit("a.png");

		verify(objectStorage).delete("a.png");
	}
}
