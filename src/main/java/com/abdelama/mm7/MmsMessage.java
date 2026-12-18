package com.abdelama.mm7;

import java.util.ArrayList;
import java.util.List;

/**
 * An MMS to submit. Addresses are phone numbers, or e-mail addresses if they contain {@code @}.
 *
 * <p>Create one with {@link #builder()}:
 *
 * <pre>{@code
 * MmsMessage msg = MmsMessage.builder()
 *         .to("447700900123")
 *         .subject("Hello")
 *         .text("A message from me")
 *         .attach(Attachment.fromFile(Path.of("picture.jpg")))
 *         .build();
 * }</pre>
 *
 * @param to          primary recipients (at least one across to/cc/bcc is required)
 * @param cc          carbon-copy recipients
 * @param bcc         blind-carbon-copy recipients
 * @param subject     subject line, or {@code null}
 * @param text        plain-text body, or {@code null}
 * @param attachments media objects
 */
public record MmsMessage(
        List<String> to,
        List<String> cc,
        List<String> bcc,
        String subject,
        String text,
        List<Attachment> attachments) {

    public MmsMessage {
        to = List.copyOf(to);
        cc = List.copyOf(cc);
        bcc = List.copyOf(bcc);
        attachments = List.copyOf(attachments);
        if (to.isEmpty() && cc.isEmpty() && bcc.isEmpty()) {
            throw new IllegalArgumentException("A message needs at least one recipient");
        }
        for (List<String> list : List.of(to, cc, bcc)) {
            for (String address : list) {
                if (address.isBlank()) {
                    throw new IllegalArgumentException("Recipient addresses must not be blank");
                }
            }
        }
    }

    /** Whether there is any text or media to send. */
    public boolean hasContent() {
        return (text != null && !text.isEmpty()) || !attachments.isEmpty();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Builder for {@link MmsMessage}. */
    public static final class Builder {
        private final List<String> to = new ArrayList<>();
        private final List<String> cc = new ArrayList<>();
        private final List<String> bcc = new ArrayList<>();
        private final List<Attachment> attachments = new ArrayList<>();
        private String subject;
        private String text;

        private Builder() {
        }

        public Builder to(String... addresses) {
            to.addAll(List.of(addresses));
            return this;
        }

        public Builder cc(String... addresses) {
            cc.addAll(List.of(addresses));
            return this;
        }

        public Builder bcc(String... addresses) {
            bcc.addAll(List.of(addresses));
            return this;
        }

        public Builder subject(String subject) {
            this.subject = subject;
            return this;
        }

        public Builder text(String text) {
            this.text = text;
            return this;
        }

        public Builder attach(Attachment attachment) {
            attachments.add(attachment);
            return this;
        }

        public MmsMessage build() {
            return new MmsMessage(to, cc, bcc, subject, text, attachments);
        }
    }
}
