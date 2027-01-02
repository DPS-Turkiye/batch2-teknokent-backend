package com.dps.teknokent.dto.responses;

import java.util.Collection;

import org.jspecify.annotations.Nullable;

import com.dps.teknokent.domain.MentorTask;

/**
 * How many of the mentors' tasks are done. {@code percent} is null when there are no tasks, so the screen can say so
 * instead of showing 0%.
 */
public record TaskCompletionResponse(int total, int completed, @Nullable Integer percent) {

	/** Rounded down, so 100 always means every task is done. */
	public static TaskCompletionResponse of(Collection<MentorTask> tasks) {
		int total = tasks.size();
		int completed = (int) tasks.stream().filter(MentorTask::completed).count();
		return new TaskCompletionResponse(total, completed, total == 0 ? null : completed * 100 / total);
	}
}
