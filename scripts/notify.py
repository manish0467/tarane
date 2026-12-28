# /// script
# requires-python = ">=3.11"
# dependencies = ["psycopg[binary]>=3.2,<4"]
# ///
"""One confirmation or one release notice per request. Dry run unless --send."""
import argparse
from email.message import EmailMessage
import os
import re
import smtplib
import ssl

SITE = "https://tarane.gettarane.workers.dev/"
RELEASES = "https://github.com/manish0467/tarane/releases/tag/"


def message(sender, recipient, topic, token, tag):
    mail = EmailMessage()
    mail["From"], mail["To"] = sender, recipient
    label = "beta invitation" if topic == "beta" else "stable release announcement"
    if not tag:
        mail["Subject"] = f"Confirm your Tarane {label}"
        body = (f"Someone requested a one-time Tarane {label} for this address.\n"
                f"To confirm within seven days of requesting it, open {SITE}#confirm={token} "
                "and press Confirm. Otherwise ignore this message.")
    else:
        mail["Subject"] = f"Tarane {tag} is available"
        body = f"Here is the {label} you requested. Read the notes and verify the APK:\n{RELEASES}{tag}"
        if topic == "beta":
            body += "\nThis is a test build. Back up your library first. Report problems without account details."
    mail.set_content(f"{body}\n\nRemove this request: {SITE}#remove={token}\n")
    return mail


def run():
    import psycopg
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("batch", choices=["confirm", "beta", "stable"])
    parser.add_argument("--tag")
    parser.add_argument("--send", action="store_true")
    args = parser.parse_args()
    if args.batch == "confirm":
        if args.tag:
            parser.error("confirm takes no tag")
        condition = "challenge_at is null and confirmed_at is null and requested_at > now()-interval '7 days'"
        stamp = "challenge_at"
    else:
        pattern = r"v\d+\.\d+\.0-beta\.[1-9]\d?" if args.batch == "beta" else r"v\d+\.\d+\.\d+"
        if not re.fullmatch(pattern, args.tag or ""):
            parser.error("a matching release tag is required")
        condition = f"topic='{args.batch}' and confirmed_at > now()-interval '90 days' and delivered_at is null"
        stamp = "delivered_at"
    with psycopg.connect(os.environ["MAIL_SENDER_DATABASE_URL"], autocommit=True) as db:
        print("Eligible requests:", db.execute(f"select count(*) from tarane_mail.requests where {condition}").fetchone()[0])
        if not args.send:
            return
        sender = os.environ["MAIL_FROM"]
        with smtplib.SMTP_SSL(os.environ["SMTP_HOST"], 465, timeout=30, context=ssl.create_default_context()) as smtp:
            smtp.login(os.environ.get("SMTP_USER", sender), os.environ["SMTP_PASSWORD"])
            for _ in range(50):
                # Commit the claim before SMTP. An uncertain delivery requires manual
                # review instead of automatically mailing a person a second time.
                row = db.execute(f"""
                    update tarane_mail.requests set {stamp}=now()
                    where token=(select token from tarane_mail.requests where {condition}
                        order by requested_at limit 1 for update skip locked)
                    returning email,topic,token""").fetchone()
                if not row:
                    break
                smtp.send_message(message(sender, *row, args.tag))


if __name__ == "__main__":
    try:
        run()
    except Exception as error:
        raise SystemExit(f"Mail stopped ({type(error).__name__}). Review the most recent claim privately.") from None
