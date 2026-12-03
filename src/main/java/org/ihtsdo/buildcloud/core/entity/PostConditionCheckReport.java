package org.ihtsdo.buildcloud.core.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

/**
 * A status report of post-condition checks for all packages in an execution.
 * <p>
 * This entity is stored via S3, not Hibernate.
 */
public class PostConditionCheckReport {

    public enum State {
        NOT_RUN("NotRun"), PASS("Pass"), FAILED("Failed"), FATAL("Fatal");
        private final String value;

        State(String value) {
            this.value = value;
        }

        @Override
        public String toString() {
            return this.value;
        }

        /**
         * Stored reports use either the enum name ({@code FAILED}) or {@link #toString()} ({@code Failed}).
         */
        @JsonCreator
        public static State fromJson(String raw) {
            return StoredCheckState.fromJson(raw, values(), State::toString, "post-condition");
        }
    }

    private String postConditionCheckName;
    private State result;
    private String message;

    public String getPostConditionCheckName() {
        return postConditionCheckName;
    }

    public void setPostConditionCheckName(String postConditionCheckName) {
        this.postConditionCheckName = postConditionCheckName;
    }

    public State getResult() {
        return result;
    }

    public void setResult(State result) {
        this.result = result;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    @Override
    public String toString() {
        return "PostConditionCheckReport [postConditionCheckName="
                + postConditionCheckName + ", result=" + result + ", message="
                + message + "]";
    }
}
