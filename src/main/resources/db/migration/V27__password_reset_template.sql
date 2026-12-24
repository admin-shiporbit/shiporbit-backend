-- TECH-9: password reset email with a link. Placeholders: {{name}}, {{resetUrl}}, {{expiryMinutes}}
INSERT INTO SO_NOTIFICATION_TEMPLATE (PURPOSE, CHANNEL, SUBJECT, BODY)
VALUES ('PASSWORD_RESET_LINK', 'EMAIL', 'Reset your password - ShipOrbit',
        '<!DOCTYPE html>
        <html lang="en">
        <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1.0"><title>Reset your password</title></head>
        <body style="margin:0; padding:0; background-color:#f4f6fb; font-family:Arial, Helvetica, sans-serif; color:#1f2937;">
          <table role="presentation" width="100%" cellpadding="0" cellspacing="0" border="0" style="background-color:#f4f6fb;">
            <tr><td align="center" style="padding:24px 12px;">
              <table role="presentation" width="600" cellpadding="0" cellspacing="0" border="0" style="width:100%; max-width:600px; background-color:#ffffff; border-radius:8px; overflow:hidden;">
                <tr><td align="center" style="background-color:#1e3a8a; padding:28px 24px;">
                  <h1 style="margin:0; font-size:28px; line-height:34px; color:#ffffff; letter-spacing:1px;">ShipOrbit</h1>
                  <p style="margin:6px 0 0; font-size:14px; color:#c7d2fe;">Ship smarter. Deliver faster.</p>
                </td></tr>
                <tr><td style="padding:32px 32px 8px;">
                  <h2 style="margin:0 0 16px; font-size:22px; color:#111827;">Hi {{name}},</h2>
                  <p style="margin:0 0 20px; font-size:15px; line-height:24px;">We received a request to reset your ShipOrbit password. Click the button below to choose a new one.</p>
                </td></tr>
                <tr><td align="center" style="padding:0 32px 8px;">
                  <a href="{{resetUrl}}" style="display:inline-block; padding:12px 28px; background-color:#1e3a8a; color:#ffffff; text-decoration:none; border-radius:6px; font-size:15px; font-weight:bold;">Reset password</a>
                </td></tr>
                <tr><td style="padding:20px 32px 8px;">
                  <p style="margin:0 0 10px; font-size:13px; line-height:20px; color:#6b7280;">If the button does not work, copy this link into your browser:<br><a href="{{resetUrl}}" style="color:#1e3a8a; word-break:break-all;">{{resetUrl}}</a></p>
                  <p style="margin:0 0 10px; font-size:13px; color:#6b7280;">This link expires in {{expiryMinutes}} minutes and can be used only once.</p>
                  <p style="margin:12px 0 0; font-size:13px; line-height:20px; color:#6b7280;">If you did not request a password reset, you can ignore this email. Your password will not change.</p>
                </td></tr>
                <tr><td align="center" style="padding:24px 32px; background-color:#f9fafb; font-size:12px; color:#9ca3af;">
                  &copy; ShipOrbit &middot; <a href="https://www.shiporbit.in" style="color:#6b7280;">www.shiporbit.in</a><br>This is an automated message, please do not reply to this email.
                </td></tr>
              </table>
            </td></tr>
          </table>
        </body>
        </html>');