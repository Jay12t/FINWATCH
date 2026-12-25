package com.finwatch.identity.infrastructure;

import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Renders FINWATCH emails. Styles are inline and the logo is text, because mail clients
 * commonly strip stylesheets and block images. In the logo, negative letter spacing pulls the W
 * under the F, and the opacity value makes the F paint on top because clients strip positioning. The dark shadow outlines the F.
 */
final class BrandedEmailTemplate {
    private static final String FONT = "font-family:Manrope,'Segoe UI',Helvetica,Arial,sans-serif;";
    private static final String PARAGRAPH =
            "<p style=\"margin:0 0 20px;font-size:15px;line-height:24px;color:#404040;\">%s</p>";
    private static final String LAYOUT = """
            <!doctype html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>{{title}}</title>
            </head>
            <body style="margin:0;padding:0;background-color:#f3f4f2;">
            <div style="display:none;max-height:0;overflow:hidden;">{{preheader}}</div>
            <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" bgcolor="#f3f4f2">
            <tr><td align="center" style="padding:32px 16px;">
            <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="max-width:520px;{{font}}">
            <tr><td bgcolor="#171717" style="padding:24px 32px;border-radius:16px 16px 0 0;">
            <table role="presentation" cellpadding="0" cellspacing="0" border="0"><tr>
            <td width="48" height="48" align="center" valign="middle" bgcolor="#050505" style="border:1px solid #373737;border-radius:12px;font-size:30px;line-height:48px;white-space:nowrap;font-weight:800;"><span style="color:#bdbdbd;letter-spacing:-.42em;opacity:.99;text-shadow:2px 0 0 #050505,-2px 0 0 #050505,0 2px 0 #050505,0 -2px 0 #050505,2px 2px 0 #050505,2px -2px 0 #050505,-2px 2px 0 #050505,-2px -2px 0 #050505;">F</span><span style="color:#c5ff45;">W</span></td>
            <td style="padding-left:14px;font-size:18px;font-weight:800;letter-spacing:.5px;color:#ffffff;">FINWATCH<span style="color:#c5ff45;">.</span></td>
            </tr></table>
            </td></tr>
            <tr><td bgcolor="#ffffff" style="padding:36px 32px 16px;">
            <h1 style="margin:0 0 14px;font-size:24px;line-height:32px;font-weight:800;color:#111111;">{{title}}</h1>
            {{content}}
            </td></tr>
            <tr><td align="center" bgcolor="#ffffff" style="padding:20px 32px 28px;border-top:1px solid #dedede;border-radius:0 0 16px 16px;font-size:12px;line-height:20px;color:#555555;">
            {{links}}<p style="margin:0;">FINWATCH &middot; Personal finance, in focus</p>
            <p style="margin:0;">You received this email because this address was used on FINWATCH.</p>
            </td></tr>
            </table>
            </td></tr>
            </table>
            </body>
            </html>
            """;

    private final Links links;

    BrandedEmailTemplate(Links links) {
        this.links = links;
    }

    Content verification(String code) {
        String html = PARAGRAPH.formatted("Enter this code on the verification screen to finish setting up your account.")
                + """
                <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="margin:0 0 20px;"><tr>
                <td align="center" bgcolor="#f3f4f2" style="padding:22px 12px;border:1px solid #dedede;border-radius:12px;">
                <div style="font-family:Consolas,'Courier New',monospace;font-size:36px;line-height:42px;font-weight:700;letter-spacing:8px;color:#111111;">{{code}}</div>
                <div style="padding-top:8px;font-size:13px;line-height:20px;color:#555555;">Expires in 1 minute</div>
                </td></tr></table>
                """.replace("{{code}}", HtmlUtils.htmlEscape(code, StandardCharsets.UTF_8.name()))
                + PARAGRAPH.formatted("<strong>Never share this code.</strong> FINWATCH will never ask you for it. "
                        + "If you did not create an account, you can ignore this email.");
        String text = "Your FINWATCH email verification code is " + code + ". It expires in 1 minute.\n\n"
                + "Enter this code on the verification screen. Never share it with anyone.\n"
                + "If you did not create an account, you can ignore this email.";
        return render("Verify your email", "Your verification code expires in 1 minute.", html, text);
    }

    Content passwordReset(String resetUrl) {
        String safeUrl = HtmlUtils.htmlEscape(resetUrl, StandardCharsets.UTF_8.name());
        String html = PARAGRAPH.formatted("We received a request to reset your FINWATCH password. "
                        + "Use the button below to choose a new one.")
                + """
                <table role="presentation" cellpadding="0" cellspacing="0" border="0" style="margin:0 0 20px;"><tr>
                <td bgcolor="#c5ff45" style="border-radius:12px;"><a href="{{url}}" style="display:inline-block;padding:14px 28px;font-size:15px;font-weight:700;color:#111111;text-decoration:none;">Reset password</a></td>
                </tr></table>
                <p style="margin:0 0 20px;font-size:13px;line-height:20px;color:#555555;">If the button does not work, open this link:<br><a href="{{url}}" style="color:#176b3b;word-break:break-all;">{{url}}</a></p>
                """.replace("{{url}}", safeUrl)
                + PARAGRAPH.formatted("This link expires in 30 minutes. If you did not ask for this, "
                        + "ignore this email and your password will stay the same.");
        String text = "Reset your FINWATCH password: " + resetUrl + "\n\n"
                + "This link expires in 30 minutes. If you did not ask for this, ignore this email.";
        return render("Reset your password", "Choose a new FINWATCH password.", html, text);
    }

    private Content render(String title, String preheader, String content, String text) {
        List<String> html = new ArrayList<>();
        StringBuilder plain = new StringBuilder(text).append("\n\nFINWATCH");
        for (Link link : links.configured()) {
            html.add("<a href=\"%s\" style=\"color:#176b3b;font-weight:700;text-decoration:none;\">%s</a>".formatted(
                    HtmlUtils.htmlEscape(link.url(), StandardCharsets.UTF_8.name()), link.label()));
            plain.append('\n').append(link.label()).append(": ").append(link.url());
        }
        String linkRow = html.isEmpty() ? "" : "<p style=\"margin:0 0 12px;font-size:13px;\">"
                + String.join(" &nbsp;&middot;&nbsp; ", html) + "</p>\n";
        return new Content(plain.toString(), LAYOUT
                .replace("{{font}}", FONT)
                .replace("{{title}}", title)
                .replace("{{preheader}}", preheader)
                .replace("{{links}}", linkRow)
                .replace("{{content}}", content));
    }

    record Content(String text, String html) {
    }

    private record Link(String label, String url) {
    }

    /** Footer links. A blank value hides that link. */
    record Links(String instagramUrl, String telegramUrl, String contactEmail) {
        Links {
            requireHttps("FINWATCH_INSTAGRAM_URL", instagramUrl);
            requireHttps("FINWATCH_TELEGRAM_URL", telegramUrl);
        }

        private List<Link> configured() {
            List<Link> configured = new ArrayList<>();
            if (hasText(instagramUrl)) configured.add(new Link("Instagram", instagramUrl.trim()));
            if (hasText(telegramUrl)) configured.add(new Link("Telegram", telegramUrl.trim()));
            if (hasText(contactEmail)) configured.add(new Link("Email us", "mailto:" + contactEmail.trim()));
            return configured;
        }

        private static void requireHttps(String setting, String url) {
            if (hasText(url) && !url.trim().startsWith("https://")) {
                throw new IllegalStateException(setting + " must start with https://");
            }
        }

        private static boolean hasText(String value) {
            return value != null && !value.isBlank();
        }
    }
}
