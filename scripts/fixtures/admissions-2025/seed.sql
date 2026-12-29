-- Synthetic data for a disposable database after loading production-schema-fixture.sql.
-- Expected results: 2 schools, 4 admissions, 5 scores, 3 sources and 2 new units.
-- Both existing departments must be reused on their stated campuses.
INSERT INTO public.universities(university_id, name, is_active, created_at, updated_at) VALUES
(990001, '검증가상대학교', true, now(), now()),
(990002, '검증가상전문대학', true, now(), now());
INSERT INTO public.university_campuses(university_id, source, external_code, campus_name)
VALUES (990001, 'FIXTURE', 'W', '서부캠퍼스'), (990001, 'FIXTURE', 'E', '동부캠퍼스');
INSERT INTO public.recruitment_units(university_id, campus_id, name, college_name, is_active)
SELECT university_id, campus_id, '경영학과', '', true
FROM public.university_campuses WHERE university_id = 990001;
