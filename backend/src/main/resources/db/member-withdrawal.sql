-- Narrow security-definer function: allows a non-admin active member to withdraw their own account cleanly.
CREATE OR REPLACE FUNCTION public.kunirank_withdraw_member(p_user_id bigint)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,public AS $$
DECLARE
  target_staff boolean;
  target_super boolean;
BEGIN
  SELECT is_staff, is_superuser INTO target_staff, target_super
  FROM public.auth_user
  WHERE id = p_user_id AND is_active = true;
  IF NOT FOUND THEN
    RETURN false;
  END IF;
  IF target_staff OR target_super THEN
    RAISE EXCEPTION 'admin cannot self-withdraw' USING ERRCODE='42501';
  END IF;

  DELETE FROM public.kunirank_member_sessions WHERE user_id = p_user_id;
  DELETE FROM public.kunirank_social_accounts WHERE user_id = p_user_id;
  DELETE FROM public.favorite_universities WHERE user_id = p_user_id;
  DELETE FROM public.favorite_recruitment_units WHERE user_id = p_user_id;
  UPDATE public.vote_sessions SET user_id = NULL WHERE user_id = p_user_id;

  UPDATE public.auth_user
  SET is_active = false,
      username = 'withdrawn_' || p_user_id || '_' || substr(replace(gen_random_uuid()::text, '-', ''), 1, 12),
      email = '',
      password = '!' || replace(gen_random_uuid()::text, '-', ''),
      first_name = '',
      last_name = ''
  WHERE id = p_user_id;

  RETURN true;
END $$;
REVOKE ALL ON FUNCTION public.kunirank_withdraw_member(bigint) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.kunirank_withdraw_member(bigint) TO kunirank_spring_member;
