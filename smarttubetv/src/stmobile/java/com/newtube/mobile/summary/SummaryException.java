package com.newtube.mobile.summary;

import androidx.annotation.Nullable;

/** Why a summary couldn't be made, as the sheet explains it. */
public final class SummaryException extends Exception {
    public enum Problem {
        /** No API key in Settings. */
        NO_KEY,
        /** A key whose service the app can't tell: pick the service in Settings. */
        UNKNOWN_SERVICE,
        /** A custom service without its address or model. */
        NEEDS_SETUP,
        /** The service refused the key (wrong, revoked, or without access). */
        BAD_KEY,
        /** The service doesn't know the model in Settings. */
        BAD_MODEL,
        /** Out of quota, or too many requests: try later. */
        QUOTA,
        /** The video has no captions to read. */
        NO_CAPTIONS,
        /** YouTube didn't give the video (private, age-gated, removed...). */
        NOT_AVAILABLE,
        /** No connection, or it dropped. */
        NETWORK,
        /** The service declined to summarize this content. */
        DECLINED,
        /** The service answered, but not with a summary. */
        BAD_ANSWER,
        /** The service failed some other way; {@link #detail} carries what it said. */
        SERVICE
    }

    public final Problem problem;
    /** The service's own words, for {@link Problem#SERVICE}; may be null. */
    @Nullable public final String detail;

    public SummaryException(Problem problem) {
        this(problem, null);
    }

    public SummaryException(Problem problem, @Nullable String detail) {
        super(problem + (detail != null ? ": " + detail : ""));
        this.problem = problem;
        this.detail = detail;
    }

    /** Problems fixed in Settings rather than by trying again. */
    public boolean needsSettings() {
        return problem == Problem.NO_KEY || problem == Problem.UNKNOWN_SERVICE || problem == Problem.NEEDS_SETUP
                || problem == Problem.BAD_KEY || problem == Problem.BAD_MODEL;
    }

    /** Problems that trying again can fix. */
    public boolean canRetry() {
        return problem == Problem.QUOTA || problem == Problem.NETWORK || problem == Problem.BAD_ANSWER
                || problem == Problem.SERVICE;
    }
}
