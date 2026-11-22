-- Apply explicitly as DB owner. No automatic application-start schema changes.
CREATE TABLE IF NOT EXISTS public.kunirank_social_accounts (
 provider varchar(16) NOT NULL CHECK (provider IN ('kakao','naver','google')),
 subject varchar(128) NOT NULL,
 user_id bigint NOT NULL REFERENCES public.auth_user(id) ON DELETE CASCADE,
 nickname varchar(150) NOT NULL,
 email varchar(254) NOT NULL DEFAULT '',
 email_verified boolean NOT NULL DEFAULT false,
 created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(provider,subject), UNIQUE(provider,user_id)
);;
CREATE TABLE IF NOT EXISTS public.kunirank_oauth_states (
 state_hash char(64) PRIMARY KEY,
 browser_hash char(64) NOT NULL,
 next_path varchar(80) NOT NULL,
 expires_at timestamptz NOT NULL
);;
CREATE INDEX IF NOT EXISTS kunirank_oauth_states_expiry ON public.kunirank_oauth_states(expires_at);;
CREATE OR REPLACE FUNCTION public.kunirank_social_member(p_provider text,p_subject text,p_nickname text,p_email text,p_verified boolean)
RETURNS bigint LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE member_id bigint;
BEGIN
 IF p_provider IS NULL OR p_provider NOT IN ('kakao','naver','google')
    OR p_subject IS NULL OR length(p_subject) NOT BETWEEN 1 AND 128
    OR p_nickname IS NULL OR length(p_nickname) NOT BETWEEN 1 AND 150
    OR p_email IS NULL OR length(p_email)>254 OR p_verified IS NULL THEN
   RAISE EXCEPTION 'invalid social profile' USING ERRCODE='22023';
 END IF;
 -- Serialize first login for this identity; never match/link by email.
 PERFORM pg_advisory_xact_lock(hashtextextended(p_provider || ':' || p_subject,0));
 SELECT user_id INTO member_id FROM public.kunirank_social_accounts WHERE provider=p_provider AND subject=p_subject;
 IF member_id IS NULL THEN
   INSERT INTO public.auth_user(username,password,email,first_name,last_name,is_active,is_staff,is_superuser,date_joined)
   VALUES('oauth_' || replace(gen_random_uuid()::text,'-',''),'!' || gen_random_uuid()::text,p_email,'','',true,false,false,CURRENT_TIMESTAMP)
   RETURNING id INTO member_id;
   INSERT INTO public.kunirank_social_accounts(provider,subject,user_id,nickname,email,email_verified)
   VALUES(p_provider,p_subject,member_id,p_nickname,p_email,p_verified);
 ELSE
   UPDATE public.kunirank_social_accounts SET nickname=p_nickname,email=p_email,email_verified=p_verified,updated_at=CURRENT_TIMESTAMP
   WHERE provider=p_provider AND subject=p_subject;
   UPDATE public.auth_user SET email=p_email WHERE id=member_id;
 END IF;
 RETURN member_id;
END $$;;
REVOKE ALL ON FUNCTION public.kunirank_social_member(text,text,text,text,boolean) FROM PUBLIC;;
