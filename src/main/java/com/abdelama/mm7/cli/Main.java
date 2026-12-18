package com.abdelama.mm7.cli;

import com.abdelama.mm7.Attachment;
import com.abdelama.mm7.Mm7Client;
import com.abdelama.mm7.Mm7Config;
import com.abdelama.mm7.Mm7Exception;
import com.abdelama.mm7.Mm7Listener;
import com.abdelama.mm7.MmsMessage;
import com.abdelama.mm7.SubmitResult;
import jakarta.xml.soap.MimeHeader;
import jakarta.xml.soap.SOAPException;
import jakarta.xml.soap.SOAPMessage;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.logging.ConsoleHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

/** Command-line entry point: {@code mm7 submit ...} and {@code mm7 listen ...}. */
public final class Main {

    static final int OK = 0;
    static final int FAILED = 1;
    static final int USAGE = 2;

    private static final String DEFAULT_CONFIG = "config.properties";
    private static final int DEFAULT_LISTEN_PORT = 3812;
    private static final String ENV_PREFIX = "MM7_";

    private static final String USAGE_TEXT = """
            Usage:
              mm7 submit [options]   Send an MMS to the MMSC
              mm7 listen [options]   Receive delivery reports, read replies and incoming messages

            Common options:
              -c, --config FILE      Settings file (default: config.properties)
              -v, --verbose          Log SOAP traffic to stderr
              -h, --help             Show this help

            submit options:
                  --to ADDRESS       Recipient number or e-mail address; repeatable
                                     (default: "recipient" from the settings file, comma separated)
                  --cc ADDRESS       Carbon-copy recipient; repeatable
                  --bcc ADDRESS      Blind-carbon-copy recipient; repeatable
              -s, --subject TEXT     Subject (default: "subject" from the settings file)
              -t, --text TEXT        Plain-text body
              -a, --attach FILE      Image, audio or video file; repeatable
                  --dry-run          Print the SOAP request instead of sending it

            listen options:
              -p, --port PORT        Port to listen on (default: "listen-port" from the settings file, or 3812)
                  --bind ADDRESS     Address to bind to (default: all interfaces)

            Any setting can also be given as an environment variable named MM7_ followed by the
            setting name in upper case with "-" replaced by "_", for example MM7_MMSC_PASSWORD.
            """;

    private final PrintStream out;
    private final PrintStream err;
    private final Map<String, String> env;

    Main(PrintStream out, PrintStream err, Map<String, String> env) {
        this.out = out;
        this.err = err;
        this.env = env;
    }

    public static void main(String[] args) {
        System.exit(new Main(System.out, System.err, System.getenv()).run(args));
    }

    int run(String[] args) {
        if (args.length == 0 || isHelp(args[0])) {
            out.print(USAGE_TEXT);
            return args.length == 0 ? USAGE : OK;
        }
        try {
            Options options = Options.parse(Arrays.copyOfRange(args, 1, args.length));
            if (options.help) {
                out.print(USAGE_TEXT);
                return OK;
            }
            if (options.verbose) {
                enableDebugLogging();
            }
            return switch (args[0]) {
                case "submit" -> submit(options);
                case "listen" -> listen(options);
                default -> throw new UsageException("Unknown command: " + args[0]);
            };
        } catch (UsageException e) {
            err.println("mm7: " + e.getMessage());
            err.println("Run 'mm7 --help' for usage.");
            return USAGE;
        }
    }

    private int submit(Options options) throws UsageException {
        Properties settings = loadSettings(options);
        MmsMessage message = buildMessage(options, settings);

        Mm7Config config;
        try {
            if (options.dryRun && settings.getProperty("mmsc-url", "").isBlank()) {
                settings.setProperty("mmsc-url", "http://localhost/mm7");
            }
            config = Mm7Config.fromProperties(settings);
        } catch (IllegalArgumentException e) {
            throw new UsageException("Bad settings: " + e.getMessage());
        }
        Mm7Client client = new Mm7Client(config);

        try {
            if (options.dryRun) {
                SOAPMessage request = client.buildSubmitRequest(message);
                for (Iterator<MimeHeader> it = request.getMimeHeaders().getAllHeaders(); it.hasNext(); ) {
                    MimeHeader h = it.next();
                    out.println(h.getName() + ": " + h.getValue());
                }
                out.println();
                request.writeTo(out);
                out.println();
                return OK;
            }
            SubmitResult result = client.submit(message);
            String summary = "status " + result.statusCode()
                    + (result.statusText() != null ? " (" + result.statusText() + ")" : "")
                    + (result.details() != null ? ": " + result.details() : "");
            if (result.isSuccess()) {
                out.println("Message accepted: " + summary
                        + (result.messageId() != null ? ", message ID " + result.messageId() : ""));
                return OK;
            }
            err.println("MMSC rejected the message: " + summary);
            return FAILED;
        } catch (Mm7Exception e) {
            err.println("mm7: " + e.getMessage());
            return FAILED;
        } catch (SOAPException | IOException e) {
            err.println("mm7: could not print the request: " + e.getMessage());
            return FAILED;
        }
    }

    private MmsMessage buildMessage(Options options, Properties settings) throws UsageException {
        List<String> to = new ArrayList<>(options.to);
        if (to.isEmpty() && options.cc.isEmpty() && options.bcc.isEmpty()) {
            for (String r : settings.getProperty("recipient", "").split(",")) {
                if (!r.isBlank()) {
                    to.add(r.trim());
                }
            }
        }
        if (to.isEmpty() && options.cc.isEmpty() && options.bcc.isEmpty()) {
            throw new UsageException("No recipient: use --to, or set 'recipient' in the settings file");
        }

        MmsMessage.Builder builder = MmsMessage.builder()
                .to(to.toArray(String[]::new))
                .cc(options.cc.toArray(String[]::new))
                .bcc(options.bcc.toArray(String[]::new))
                .subject(options.subject != null ? options.subject : blankToNull(settings.getProperty("subject")))
                .text(options.text);
        for (Path file : options.attachments) {
            try {
                builder.attach(Attachment.fromFile(file));
            } catch (NoSuchFileException e) {
                throw new UsageException("Attachment not found: " + file);
            } catch (IOException e) {
                throw new UsageException("Could not read attachment " + file + ": " + e.getMessage());
            }
        }
        MmsMessage message;
        try {
            message = builder.build();
        } catch (IllegalArgumentException e) {
            throw new UsageException(e.getMessage());
        }
        if (!message.hasContent()) {
            throw new UsageException("Nothing to send: use --text and/or --attach");
        }
        return message;
    }

    private int listen(Options options) throws UsageException {
        Properties settings = loadSettings(options);
        int port = DEFAULT_LISTEN_PORT;
        String configured = options.port != null ? options.port : blankToNull(settings.getProperty("listen-port"));
        if (configured != null) {
            try {
                port = Integer.parseInt(configured.trim());
            } catch (NumberFormatException e) {
                throw new UsageException("Not a port number: " + configured);
            }
        }
        InetSocketAddress address = options.bind != null
                ? new InetSocketAddress(options.bind, port)
                : new InetSocketAddress(port);

        CountDownLatch stopped = new CountDownLatch(1);
        try (Mm7Listener listener = Mm7Listener.start(address, this::print)) {
            Runtime.getRuntime().addShutdownHook(new Thread(stopped::countDown));
            out.println("Listening for MM7 requests on port " + listener.port() + " (Ctrl+C to stop)");
            stopped.await();
        } catch (IOException e) {
            err.println("mm7: could not listen on " + address + ": " + e.getMessage());
            return FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return OK;
    }

    private void print(Mm7Listener.Request request) {
        StringBuilder line = new StringBuilder()
                .append(LocalTime.now().truncatedTo(ChronoUnit.SECONDS)).append(' ').append(request.type());
        if (request.transactionId() != null) {
            line.append(" transaction=").append(request.transactionId());
        }
        request.fields().forEach((k, v) -> line.append(' ').append(k).append('=').append(v));
        for (Attachment a : request.attachments()) {
            line.append(" attachment=").append(a.contentType()).append(" (").append(a.data().length).append(" bytes)");
        }
        synchronized (out) {
            out.println(line);
        }
    }

    /** Settings from the file (if any), overridden by MM7_* environment variables. */
    Properties loadSettings(Options options) throws UsageException {
        Properties settings = new Properties();
        Path file = Path.of(options.config != null ? options.config : DEFAULT_CONFIG);
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                settings.load(in);
            } catch (IOException e) {
                throw new UsageException("Could not read " + file + ": " + e.getMessage());
            }
        } else if (options.config != null) {
            throw new UsageException("Settings file not found: " + file);
        }
        env.forEach((name, value) -> {
            if (name.startsWith(ENV_PREFIX) && name.length() > ENV_PREFIX.length()) {
                String key = name.substring(ENV_PREFIX.length()).toLowerCase(Locale.ROOT).replace('_', '-');
                settings.setProperty(key, value);
            }
        });
        return settings;
    }

    private static void enableDebugLogging() {
        Logger logger = Logger.getLogger("com.abdelama.mm7");
        logger.setLevel(Level.FINE);
        ConsoleHandler handler = new ConsoleHandler();
        handler.setLevel(Level.FINE);
        handler.setFormatter(new SimpleFormatter());
        logger.addHandler(handler);
        logger.setUseParentHandlers(false);
    }

    private static boolean isHelp(String arg) {
        return arg.equals("-h") || arg.equals("--help") || arg.equals("help");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Parsed command-line options. */
    static final class Options {
        String config;
        boolean verbose;
        boolean help;
        boolean dryRun;
        final List<String> to = new ArrayList<>();
        final List<String> cc = new ArrayList<>();
        final List<String> bcc = new ArrayList<>();
        String subject;
        String text;
        final List<Path> attachments = new ArrayList<>();
        String port;
        String bind;

        static Options parse(String[] args) throws UsageException {
            Options o = new Options();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                String inlineValue = null;
                if (arg.startsWith("--") && arg.contains("=")) {
                    inlineValue = arg.substring(arg.indexOf('=') + 1);
                    arg = arg.substring(0, arg.indexOf('='));
                }
                switch (arg) {
                    case "-h", "--help" -> o.help = true;
                    case "-v", "--verbose" -> o.verbose = true;
                    case "--dry-run" -> o.dryRun = true;
                    case "-c", "--config", "--to", "--cc", "--bcc", "-s", "--subject", "-t", "--text",
                         "-a", "--attach", "-p", "--port", "--bind" -> {
                        String value;
                        if (inlineValue != null) {
                            value = inlineValue;
                        } else if (i + 1 < args.length) {
                            value = args[++i];
                        } else {
                            throw new UsageException("Missing value for " + arg);
                        }
                        switch (arg) {
                            case "-c", "--config" -> o.config = value;
                            case "--to" -> o.to.add(value);
                            case "--cc" -> o.cc.add(value);
                            case "--bcc" -> o.bcc.add(value);
                            case "-s", "--subject" -> o.subject = value;
                            case "-t", "--text" -> o.text = value;
                            case "-a", "--attach" -> o.attachments.add(Path.of(value));
                            case "-p", "--port" -> o.port = value;
                            default -> o.bind = value;
                        }
                    }
                    default -> throw new UsageException(
                            arg.startsWith("-") ? "Unknown option: " + arg : "Unexpected argument: " + arg);
                }
            }
            return o;
        }
    }

    static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }
}
