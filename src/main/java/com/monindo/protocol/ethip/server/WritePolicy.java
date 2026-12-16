package com.monindo.protocol.ethip.server;

import java.util.HashSet;
import java.util.Set;

/**
 * What clients may change. EtherNet/IP does not authenticate clients, so everything is denied until the
 * application allows it by name.
 */
public final class WritePolicy {

    private final boolean reset;
    private final boolean allTags;
    private final Set<String> tags;
    private final Set<Integer> assemblies;

    private WritePolicy(Builder b) {
        this.reset = b.reset;
        this.allTags = b.allTags;
        this.tags = Set.copyOf(b.tags);
        this.assemblies = Set.copyOf(b.assemblies);
    }

    /**
     * Returns the policy that refuses every change.
     *
     * @return the default policy
     */
    public static WritePolicy denyAll() {
        return new Builder().build();
    }

    /**
     * Starts a policy.
     *
     * @return the builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Returns whether clients may reset the device.
     *
     * @return {@code true} when Reset is allowed
     */
    public boolean allowsReset() {
        return reset;
    }

    /**
     * Returns whether clients may write a tag.
     *
     * @param name tag name
     * @return {@code true} when allowed
     */
    public boolean allowsTag(String name) {
        return allTags || tags.contains(name);
    }

    /**
     * Returns whether clients may write the data of an assembly.
     *
     * @param instance assembly instance
     * @return {@code true} when allowed
     */
    public boolean allowsAssembly(int instance) {
        return assemblies.contains(instance);
    }

    /** Collects what is allowed. */
    public static final class Builder {

        private boolean reset;
        private boolean allTags;
        private final Set<String> tags = new HashSet<>();
        private final Set<Integer> assemblies = new HashSet<>();

        private Builder() {
        }

        /**
         * Allows the Reset service of the Identity object. The application acts on it with a listener.
         *
         * @return this builder
         */
        public Builder allowReset() {
            this.reset = true;
            return this;
        }

        /**
         * Allows writes to one tag.
         *
         * @param name tag name; {@code Program:<program>.<tag>} for a program tag
         * @return this builder
         */
        public Builder allowTag(String name) {
            tags.add(name);
            return this;
        }

        /**
         * Allows writes to every tag.
         *
         * @return this builder
         */
        public Builder allowAllTags() {
            this.allTags = true;
            return this;
        }

        /**
         * Allows writes to the data of one assembly.
         *
         * @param instance assembly instance
         * @return this builder
         */
        public Builder allowAssembly(int instance) {
            assemblies.add(instance);
            return this;
        }

        /**
         * Creates the policy.
         *
         * @return the policy
         */
        public WritePolicy build() {
            return new WritePolicy(this);
        }
    }
}
