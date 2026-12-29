DROP SCHEMA member RESTRICT;

CREATE TABLE public.members (
    id uuid PRIMARY KEY,
    code uuid UNIQUE NOT NULL CHECK (code <> id),
    version bigint NOT NULL CHECK (version >= 0),
    status text NOT NULL,
    name text,
    kana text,
    birth_date date,
    phone text,
    address text,
    gender text,
    CHECK (
        (status = 'PROVISIONAL' AND num_nonnulls(name, kana, birth_date, phone, address, gender) = 0)
        OR (status = 'FULL' AND num_nonnulls(name, kana, birth_date, phone, address) = 5)
    )
);

CREATE TABLE public.registration_consent (
    member_id uuid PRIMARY KEY REFERENCES public.members,
    terms_version text NOT NULL,
    accepted_at timestamptz NOT NULL,
    newsletter boolean NOT NULL DEFAULT false,
    direct_mail boolean NOT NULL DEFAULT false
);

CREATE TABLE public.identity_link (
    issuer text NOT NULL,
    subject text NOT NULL,
    member_id uuid UNIQUE NOT NULL REFERENCES public.members,
    PRIMARY KEY (issuer, subject)
);
