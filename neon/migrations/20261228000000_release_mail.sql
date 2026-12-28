-- Dedicated one-time notifications. No access to the legacy sign-in table.
begin;
create schema tarane_mail;
revoke all on schema tarane_mail from public;
create table tarane_mail.requests (
    email text not null check (length(email) between 3 and 254),
    topic text not null check (topic in ('beta', 'stable')),
    token uuid not null unique default gen_random_uuid(),
    requested_at timestamptz not null default now(),
    challenge_at timestamptz,
    confirmed_at timestamptz,
    delivered_at timestamptz,
    primary key (email, topic)
);
revoke all on tarane_mail.requests from public;

create function tarane_mail.request(address text, interest text) returns void
language sql security definer set search_path = pg_catalog as $$
    insert into tarane_mail.requests(email, topic) values (lower(address), interest)
    on conflict do nothing;
$$;
create function tarane_mail.respond(key uuid, consent boolean) returns boolean
language plpgsql security definer set search_path = pg_catalog as $$
begin
    if consent then
        update tarane_mail.requests set confirmed_at = now()
        where token = key and challenge_at is not null and confirmed_at is null
          and requested_at > now() - interval '7 days';
    else
        delete from tarane_mail.requests where token = key;
    end if;
    return found;
end;
$$;
create function tarane_mail.expire() returns void
language sql security definer set search_path = pg_catalog as $$
    delete from tarane_mail.requests where
        (confirmed_at is null and requested_at <= now() - interval '7 days')
        or confirmed_at <= now() - interval '90 days'
        or delivered_at <= now() - interval '7 days';
$$;
revoke execute on all functions in schema tarane_mail from public;
-- Grant the dedicated Worker role USAGE on this schema and EXECUTE on these
-- functions only. The offline sender needs separate SELECT/UPDATE privileges.
commit;
