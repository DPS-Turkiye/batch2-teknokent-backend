package com.dps.teknokent.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Removes stored objects in step with the transaction that changed their rows: a new upload goes again if the
 * transaction rolls back, and a deleted row's object goes only once the deletion has committed. A storage hiccup
 * leaves an orphaned object rather than a row pointing at nothing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StoredObjectCleanup {

	private final ObjectStorage objectStorage;

	public void deleteIfRolledBack(String s3Key) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCompletion(int status) {
				if (status == STATUS_ROLLED_BACK) {
					delete(s3Key);
				}
			}
		});
	}

	public void deleteAfterCommit(String s3Key) {
		if (!TransactionSynchronizationManager.isSynchronizationActive()) {
			delete(s3Key);
			return;
		}
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				delete(s3Key);
			}
		});
	}

	private void delete(String s3Key) {
		try {
			objectStorage.delete(s3Key);
		} catch (RuntimeException error) {
			log.warn("Stored object {} could not be removed: {}", s3Key, error.getMessage());
		}
	}
}
