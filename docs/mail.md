# One-time beta and release mail

The public form requests **one** topic per address at a time. Each topic has its own
private token. Running the sender is a separate, manual step. No announcement is
scheduled automatically. Until configured, the endpoint returns 503.

## Set up privately

1. Use an isolated Neon database. Apply `neon/migrations/20261228000000_release_mail.sql`
   as its owner. Do not grant access to historical sign-in tables or transfer their rows.
2. Create two restricted login roles without inherited admin privileges. If named
   `mail_worker` and `mail_sender`, the required grants are:

   ```sql
   grant usage on schema tarane_mail to mail_worker, mail_sender;
   grant execute on all functions in schema tarane_mail to mail_worker;
   grant select, update(challenge_at, delivered_at) on tarane_mail.requests to mail_sender;
   ```

3. Set the Worker secret `MAIL_DATABASE_URL` to the worker role's TLS connection
   string. Keep the sender URI, `MAIL_SENDER_DATABASE_URL`, off the Worker. Confirm
   rate-limit namespace `383041` is unused before deployment. The daily cleanup
   runs at 03:23 UTC. Verify it runs; if disabled, call `select tarane_mail.expire()`
   daily as the owner. Store no addresses, tokens or mail transcripts in logs.
4. For local delivery use `MAIL_FROM`, `SMTP_HOST`, `SMTP_PASSWORD` and optionally
   `SMTP_USER` from a private environment. SMTP uses TLS on port 465. Set the
   sender address to a mailbox you monitor. Never commit credentials or share logs.

## Process requests

Use `uv run scripts/notify.py confirm` to count eligible requests. Only after
checking the sender, append `--send` to process up to 50. Run confirmation batches
daily while enrolment is open. Use the same process with `beta --tag v1.4.0-beta.1`
or `stable --tag v1.4.0` **only after verifying the corresponding public release**.
These tags are examples. Preview mode sends nothing. An interrupted send leaves a
claim: check the sending mailbox privately before deciding whether to reset it.

Test both topics with a controlled inbox. Confirm one, remove the other, and verify
that a second dry run has no duplicate recipients. Unconfirmed requests expire
after seven days. Confirmed requests expire after 90 days or seven days after
the delivery attempt, whichever comes first. Handle private deletion requests
from the registered address separately for the list and for older Neon reports.
