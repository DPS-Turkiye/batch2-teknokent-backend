package com.dps.teknokent.domain;

/** A member asking to leave, or the team leader asking to remove a member or to make them the new leader. */
public enum TeamChangeKind {
	LEAVE,
	REMOVE,
	/** The leader hands the lead to the member and stays in the team; nobody leaves. */
	LEADER
}
