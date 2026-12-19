package com.monindo.protocol.ethip.server;

import java.util.HashSet;
import java.util.Set;

/**
 * What clients may change. EtherNet/IP does not authenticate clients, so everything is denied until the
 * application allows it by name. Give the policy to {@link EthipServer.Builder#policy(WritePolicy)}.
 * {@snippet class=JavadocSnippetsTest region=policy}
 *
 * <p>The policy covers:
 * <ul>
 * <li>tag writes, by the name of the tag: a name allows its elements and members too;</li>
 * <li>assembly writes, by instance: Set_Attribute_Single, the output data of an I/O connection, and its
 *     configuration data;</li>
 * <li>the Reset service of the Identity object.</li>
 * </ul>
 * A refused request gets status 0x0F (privilege violation) and gives a
 * {@link com.monindo.protocol.ethip.diagnostics.DiagnosticEvent.Type#SECURITY_REFUSED SECURITY_REFUSED} event, which
 * names the builder method that allows it. A policy cannot change: build a new server to change it.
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
     * Returns the policy that refuses every change. This is the default of the server.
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
     * @param name tag name, the full name for a program tag; compared exactly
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

    /** Collects what is allowed. A builder is not safe for use by many threads. */
    public static final class Builder {

        private boolean reset;
        private boolean allTags;
        private final Set<String> tags = new HashSet<>();
        private final Set<Integer> assemblies = new HashSet<>();

        private Builder() {
        }

        /**
         * Allows the Reset service of the Identity object. The server does not restart: the application acts on it
         * with {@link EthipServer.Builder#onReset(Runnable)}.
         *
         * @return this builder
         */
        public Builder allowReset() {
            this.reset = true;
            return this;
        }

        /**
         * Allows writes to one tag, its elements and its members.
         *
         * @param name tag name; {@code Program:<program>.<tag>} for a program tag
         * @return this builder
         */
        public Builder allowTag(String name) {
            tags.add(name);
            return this;
        }

        /**
         * Allows writes to every tag, also the tags that the application adds later. Prefer
         * {@link #allowTag(String)} for each tag that clients must write.
         *
         * @return this builder
         */
        public Builder allowAllTags() {
            this.allTags = true;
            return this;
        }

        /**
         * Allows writes to the data of one assembly. An exclusive-owner I/O connection needs it for its output
         * assembly, and for its configuration assembly when the originator sends configuration data.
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
