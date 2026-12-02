/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.kyngs.librelogin.common.mail;

import jakarta.activation.DataHandler;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.util.ByteArrayDataSource;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Objects;
import java.util.Properties;
import xyz.kyngs.librelogin.api.mail.EmailHandler;
import xyz.kyngs.librelogin.common.AuthenticLibreLogin;
import xyz.kyngs.librelogin.common.config.ConfigurationKeys;
import xyz.kyngs.librelogin.common.util.GeneralUtil;

/**
 * Default implementation of {@link EmailHandler} using Jakarta Mail (Eclipse Angus) over SMTP.
 *
 * <p>Supports automated TLS/SSL protocol negotiation based on the configured SMTP port:
 *
 * <ul>
 *   <li><b>Port 465:</b> SMTPS with implicit SSL on connect and strict certificate identity
 *       verification.
 *   <li><b>Port 587:</b> SMTP with explicit STARTTLS requirement and strict certificate identity
 *       verification.
 *   <li><b>Other ports:</b> STARTTLS when the server offers it, without certificate identity
 *       verification; plain text otherwise.
 * </ul>
 *
 * Also manages thread context classloader switching during transmission to prevent JavaMail service
 * provider lookup failures.
 *
 * <p>This class is thread-safe.
 */
public class AuthenticEMailHandler implements EmailHandler {

    private final AuthenticLibreLogin<?, ?> plugin;

    /**
     * Constructs a new {@code AuthenticEMailHandler} with the given plugin instance.
     *
     * @param plugin the plugin instance providing configuration and message templates
     */
    public AuthenticEMailHandler(AuthenticLibreLogin<?, ?> plugin) {
        this.plugin = plugin;
    }

    @Override
    public void sendEmail(String email, String subject, String content) {
        plugin.reportMainThread();
        Objects.requireNonNull(email, "email must not be null");
        Objects.requireNonNull(subject, "subject must not be null");
        Objects.requireNonNull(content, "content must not be null");

        var config = plugin.getConfiguration();
        var port = config.get(ConfigurationKeys.MAIL_PORT);
        var username = config.get(ConfigurationKeys.MAIL_USERNAME);
        boolean auth = username != null && !username.isBlank();

        var props = new Properties();
        props.put("mail.smtp.host", config.get(ConfigurationKeys.MAIL_HOST));
        props.put("mail.smtp.port", String.valueOf(port));
        props.put("mail.smtp.auth", String.valueOf(auth));
        props.put("mail.smtp.connectiontimeout", "5000");
        props.put("mail.smtp.timeout", "5000");
        props.put("mail.smtp.writetimeout", "5000");
        switch (port) {
            // Angus verifies the certificate and the server identity by default.
            case 465 -> props.put("mail.smtp.ssl.enable", "true");
            case 587 -> {
                props.put("mail.smtp.starttls.enable", "true");
                props.put("mail.smtp.starttls.required", "true");
            }
            default -> {
                // Opportunistic STARTTLS: credentials and reset codes are encrypted whenever the
                // server offers it. The host name is not checked, but Angus still requires a
                // certificate the JVM trusts: a relay with a self-signed certificate needs it in
                // the trust store (or no STARTTLS at all). Use 465 or 587 for verified TLS.
                props.put("mail.smtp.starttls.enable", "true");
                props.put("mail.smtp.ssl.checkserveridentity", "false");
            }
        }

        // Jakarta Mail finds its (relocated) providers through the context class loader.
        var previousClassLoader = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(getClass().getClassLoader());
            var message = new MimeMessage(Session.getInstance(props));
            message.setFrom(
                    new InternetAddress(
                            config.get(ConfigurationKeys.MAIL_EMAIL),
                            config.get(ConfigurationKeys.MAIL_SENDER),
                            StandardCharsets.UTF_8.name()));
            message.setRecipient(Message.RecipientType.TO, new InternetAddress(email, true));
            message.setSubject(subject, StandardCharsets.UTF_8.name());
            message.setSentDate(new Date());
            // Written from a DataSource: no content handler (mailcap) lookup is needed.
            message.setDataHandler(
                    new DataHandler(
                            new ByteArrayDataSource(
                                    content.getBytes(StandardCharsets.UTF_8),
                                    "text/html; charset=UTF-8")));
            if (auth) {
                Transport.send(message, username, config.get(ConfigurationKeys.MAIL_PASSWORD));
            } else {
                Transport.send(message);
            }
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new RuntimeException(e);
        } finally {
            Thread.currentThread().setContextClassLoader(previousClassLoader);
        }
    }

    @Override
    public void sendTestMail(String email) {
        sendEmail(
                email,
                java.util.Objects.requireNonNullElse(
                        plugin.getMessages().getRawMessage("email.test-subject"),
                        "LibreLogin Next test mail"),
                java.util.Objects.requireNonNullElse(
                        plugin.getMessages().getRawMessage("email.test-content"),
                        "LibreLogin Next can send emails."));
    }

    @Override
    public void sendPasswordResetMail(String email, String token, String username, String ip) {
        String senderName =
                java.util.Objects.requireNonNullElse(
                        plugin.getConfiguration().get(ConfigurationKeys.MAIL_SENDER), "LibreLogin");
        String rawSubject =
                java.util.Objects.requireNonNullElse(
                        plugin.getMessages().getRawMessage("email.password-reset-subject"),
                        "Reset your password on %server%");
        String rawContent =
                java.util.Objects.requireNonNullElse(
                        plugin.getMessages().getRawMessage("email.password-reset-content"),
                        "Hello %name%!<br>Password reset code: <b>%code%</b>");

        sendEmail(
                email,
                rawSubject.replace("%server%", senderName),
                rawContent
                        .replace("%server%", GeneralUtil.escapeHtml(senderName))
                        .replace("%code%", GeneralUtil.escapeHtml(token))
                        .replace("%ip%", GeneralUtil.escapeHtml(ip))
                        .replace("%name%", GeneralUtil.escapeHtml(username)));
    }

    @Override
    public void sendVerificationMail(String email, String token, String username) {
        String senderName =
                java.util.Objects.requireNonNullElse(
                        plugin.getConfiguration().get(ConfigurationKeys.MAIL_SENDER), "LibreLogin");
        String rawSubject =
                java.util.Objects.requireNonNullElse(
                        plugin.getMessages().getRawMessage("email.verification-subject"),
                        "Verify your email on %server%");
        String rawContent =
                java.util.Objects.requireNonNullElse(
                        plugin.getMessages().getRawMessage("email.verification-content"),
                        "Hello %name%!<br>Email verification code: <b>%code%</b>");

        sendEmail(
                email,
                rawSubject.replace("%server%", senderName),
                rawContent
                        .replace("%name%", GeneralUtil.escapeHtml(username))
                        .replace("%server%", GeneralUtil.escapeHtml(senderName))
                        .replace("%code%", GeneralUtil.escapeHtml(token)));
    }
}
