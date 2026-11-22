-- Apply after social-login.sql as DB owner; keep auth_user write access restricted.
GRANT SELECT ON public.kunirank_social_accounts TO kunirank_spring_member;
GRANT SELECT,INSERT,DELETE ON public.kunirank_oauth_states TO kunirank_spring_member;
GRANT EXECUTE ON FUNCTION public.kunirank_social_member(text,text,text,text,boolean) TO kunirank_spring_member;
