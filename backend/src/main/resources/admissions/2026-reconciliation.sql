-- 2026 Korean admissions. Run in a single serializable transaction with verified input only.
-- Input fingerprints cover all affected prior results, fields and scores, including held values.
DO $admissions$
DECLARE
    affected integer;
BEGIN
    IF NOT (
        WITH target AS (
            SELECT * FROM public.admission_results WHERE admission_year=2026
              AND ((university_id IN (34,179,292) AND admission_phase='JEONGSI') OR university_id=309)
        ), rows_now AS (
            SELECT university_id, count(*) AS nr,
                md5(string_agg(concat_ws('|',result_id,recruitment_unit_id,source_id,admission_phase,
                    selection_category,selection_name,recruitment_group,coalesce(recruitment_count,-1),
                    coalesce(applicant_count,-1),coalesce(registered_count,-1),coalesce(competition_rate,-1)::numeric(10,3)),
                    ',' ORDER BY result_id)) AS rh
            FROM target GROUP BY university_id
        ), scores_now AS (
            SELECT r.university_id,count(*) AS nm,
                md5(string_agg(concat_ws('|',m.result_id,m.metric_code,m.unit,m.value::numeric(12,5)),
                    ',' ORDER BY m.result_id, m.metric_code)) AS mh
            FROM public.admission_metrics m JOIN target r USING(result_id) GROUP BY r.university_id
        ), reviewed(university_id,nr,rh,nm,mh) AS (VALUES
            (34,230,'9007428c54728a6eb32f7c4202967aad',1364,'e557ae40beca487a423ab291eeb78610'),
            (179,117,'3d809b8ab958bd75a043f09a8be9d7ae',50,'876757a5ba79fae891510ba73865234f'),
            (292,132,'278520bc4f4ca377f273b131c075abdc',432,'640fae93f76801caf90bea1af08dcc0a'),
            (309,106,'c047a21bc3d511463f74f671d7efe679',188,'3dc9696f74b9a9173f869f8b6893ad11')
        )
        SELECT count(*)=4 AND NOT EXISTS(SELECT 1 FROM public.recruitment_units WHERE university_id=69)
            AND NOT EXISTS(SELECT 1 FROM public.admission_results WHERE university_id=69 AND admission_year=2026)
        FROM reviewed JOIN rows_now USING(university_id,nr,rh) JOIN scores_now USING(university_id,nm,mh)
    ) THEN RAISE EXCEPTION 'Admissions input changed or already reconciled' USING ERRCODE='P2026'; END IF;

    CREATE TEMP TABLE cited (k int primary key, school bigint, link text, label text, sid bigint) ON COMMIT DROP;
    INSERT INTO cited(k,school,link,label) VALUES
    (1,309,'https://www.ok.ac.kr/ipsi/contents.do?key=5036','충청대 수시1차 · 2026학년도'),
    (2,309,'https://www.ok.ac.kr/ipsi/contents.do?key=5037','충청대 수시2차 · 2026학년도'),
    (3,309,'https://www.ok.ac.kr/ipsi/contents.do?key=5038','충청대 정시 · 2026학년도'),
    (4,179,'https://addon.jinhakapply.com/RatioV1/RatioH/Ratio10880541.html','서원대 정시 원서접수 최종 마감 · 2026학년도'),
    (5,69,'https://ipsi.kcn.ac.kr/select/persent/2026.do','군산간호대 지원율 현황 · 2026학년도'),
    (6,34,'https://addon.jinhakapply.com/RatioV1/RatioH/Ratio10170861.html','경상국립대 정시 원서접수 최종 마감 · 2026학년도'),
    (7,292,'https://addon.jinhakapply.com/RatioV1/RatioH/Ratio11350571.html','국립창원대 정시 원서접수 최종 마감 · 2026학년도');

    -- Individual rows only. No inference by department alone. Null means not reported for this track.
    -- Preserve final quotas for Seowon. Joint quotas have per-unit applicants but no per-unit rate.
    CREATE TEMP TABLE revised (rid bigint primary key, uid bigint, q int, n int, rate numeric, k int REFERENCES cited(k)) ON COMMIT DROP;
    INSERT INTO revised VALUES
    (190597,11131,77,674,8.75,1),
    (190675,11131,33,59,1.79,1),
    (190599,11133,35,131,3.74,1),
    (190602,11136,20,71,3.55,1),
    (190678,11136,14,5,0.36,1),
    (190600,11134,56,181,3.23,1),
    (190601,11135,37,118,3.19,1),
    (190603,11137,27,43,1.59,1),
    (190598,11132,32,105,3.28,1),
    (190604,11138,58,204,3.52,1),
    (190606,11140,23,43,1.87,1),
    (190680,11140,1,0,0,1),
    (190607,11141,35,45,1.29,1),
    (190681,11141,10,1,0.1,1),
    (190605,11139,26,36,1.38,1),
    (190679,11139,2,2,1,1),
    (190672,11152,18,10,0.56,1),
    (190694,11152,8,1,0.13,1),
    (190609,11143,20,66,3.3,1),
    (190683,11143,1,1,1,1),
    (190610,11144,23,26,1.13,1),
    (190684,11144,4,3,0.75,1),
    (190608,11142,24,82,3.42,1),
    (190682,11142,4,12,3,1),
    (190611,11145,28,39,1.39,1),
    (190593,11127,24,90,3.75,1),
    (190591,11125,23,46,2,1),
    (190594,11128,44,79,1.8,1),
    (190592,11126,90,43,0.48,1),
    (190595,11129,27,49,1.81,1),
    (190617,11151,5,6,1.2,1),
    (190612,11146,19,54,2.84,1),
    (190685,11146,6,3,0.5,1),
    (190615,11149,28,58,2.07,1),
    (190687,11149,2,1,0.5,1),
    (190613,11147,21,31,1.48,1),
    (190686,11147,5,6,1.2,1),
    (190614,11148,30,32,1.07,1),
    (190616,11150,20,32,1.6,1),
    (190624,11131,17,423,24.88,2),
    (190676,11131,8,24,3,2),
    (190626,11133,3,72,24,2),
    (190629,11136,4,28,7,2),
    (190627,11134,8,124,15.5,2),
    (190628,11135,2,43,21.5,2),
    (190630,11137,2,10,5,2),
    (190625,11132,2,44,22,2),
    (190631,11138,1,33,33,2),
    (190633,11140,1,9,9,2),
    (190634,11141,3,9,3,2),
    (190688,11141,1,1,1,2),
    (190632,11139,1,10,10,2),
    (190673,11152,1,2,2,2),
    (190695,11152,1,1,1,2),
    (190636,11143,8,33,4.13,2),
    (190637,11144,1,7,7,2),
    (190690,11144,1,1,1,2),
    (190635,11142,10,37,3.7,2),
    (190689,11142,1,6,6,2),
    (190638,11145,1,17,17,2),
    (190620,11127,1,39,39,2),
    (190618,11125,2,21,10.5,2),
    (190621,11128,5,41,8.2,2),
    (190619,11126,20,21,1.05,2),
    (190622,11129,2,17,8.5,2),
    (190644,11151,5,1,0.2,2),
    (190639,11146,2,17,8.5,2),
    (190691,11146,1,0,0,2),
    (190642,11149,2,18,9,2),
    (190693,11149,1,2,2,2),
    (190640,11147,2,11,5.5,2),
    (190692,11147,1,2,2,2),
    (190641,11148,4,11,2.75,2),
    (190643,11150,9,19,2.11,2),
    (190651,11131,11,225,20.45,3),
    (190677,11131,4,2,0.5,3),
    (190653,11133,2,23,11.5,3),
    (190656,11136,1,5,5,3),
    (190654,11134,2,27,13.5,3),
    (190655,11135,1,3,3,3),
    (190657,11137,1,11,11,3),
    (190652,11132,1,10,10,3),
    (190650,11130,26,30,1.15,3),
    (190658,11138,1,11,11,3),
    (190660,11140,1,5,5,3),
    (190661,11141,1,32,32,3),
    (190659,11139,1,10,10,3),
    (190674,11152,1,9,9,3),
    (190696,11152,1,0,0,3),
    (190663,11143,1,25,25,3),
    (190664,11144,1,20,20,3),
    (190662,11142,1,17,17,3),
    (190665,11145,1,10,10,3),
    (190647,11127,1,18,18,3),
    (190645,11125,1,7,7,3),
    (190648,11128,1,18,18,3),
    (190646,11126,10,45,4.5,3),
    (190649,11129,1,10,10,3),
    (190671,11151,30,13,0.43,3),
    (190666,11146,1,12,12,3),
    (190669,11149,2,7,3.5,3),
    (190667,11147,1,7,7,3),
    (190668,11148,1,5,5,3),
    (190670,11150,6,13,2.17,3),
    (161630,4085,1,18,18,null),
    (161628,4086,2,38,19,null),
    (161635,8922,1,32,32,null),
    (161632,7150,2,17,8.5,null),
    (161633,4087,2,50,25,null),
    (161636,8924,1,24,24,null),
    (161634,4099,2,14,14,null),
    (161631,4101,3,44,22,null),
    (161582,4074,1,15,15,null),
    (161589,4076,1,24,24,null),
    (161591,4079,1,16,16,null),
    (161579,4080,10,95,9.5,null),
    (161593,4081,8,31,3.9,null),
    (161581,4089,2,51,25.5,null),
    (161603,8927,2,30,15,null),
    (161596,4092,1,11,11,null),
    (161602,8928,8,113,14.1,null),
    (161584,4094,2,29,14.5,null),
    (161598,4095,7,43,6.1,null),
    (161604,4096,2,26,13,null),
    (161597,7151,1,8,8,null),
    (161595,8925,1,25,25,null),
    (161599,8926,8,106,13.3,null),
    (161585,8921,2,31,15.5,null),
    (161586,8923,1,16,16,null),
    (161614,4088,null,0,null,null),
    (161659,4088,null,3,null,null),
    (161606,4089,null,2,null,null),
    (161643,4089,null,1,null,null),
    (161618,8927,null,0,null,null),
    (161662,8927,null,0,null,null),
    (161609,4092,null,0,null,null),
    (161654,4092,null,0,null,null),
    (161617,8928,null,0,null,null),
    (161661,8928,null,1,null,null),
    (161607,4094,null,0,null,null),
    (161665,4094,null,1,null,null),
    (161612,4095,null,1,null,null),
    (161657,4095,null,0,null,null),
    (161619,4096,null,1,null,null),
    (161663,4096,null,1,null,null),
    (161610,4098,null,3,null,null),
    (161655,4098,null,0,null,null),
    (161615,4106,null,1,null,null),
    (161658,4106,null,1,null,null),
    (161611,7151,null,0,null,null),
    (161656,7151,null,0,null,null),
    (161616,4102,null,2,null,null),
    (161660,4102,null,1,null,null),
    (161608,8925,null,0,null,null),
    (161653,8925,null,0,null,null),
    (161613,8926,null,0,null,null),
    (161664,8926,null,2,null,null),
    (161605,8921,null,0,null,null),
    (161640,8921,null,0,null,null),
    (139633,336,null,null,null,null),
    (139635,265,null,null,null,null),
    (139636,266,null,null,null,null),
    (139637,270,null,null,null,null),
    (139638,268,null,null,null,null),
    (139639,269,null,null,null,null),
    (139640,343,null,null,null,null),
    (139641,351,null,null,null,null),
    (139642,316,null,null,null,null),
    (139643,264,null,null,null,null),
    (139644,267,null,null,null,null),
    (139645,344,null,null,null,null),
    (139646,347,null,null,null,null),
    (139647,299,null,null,null,null),
    (139648,348,null,null,null,null),
    (139649,298,null,null,null,null),
    (139650,315,null,null,null,null),
    (139651,340,null,null,null,null),
    (139652,346,null,null,null,null),
    (139653,342,null,null,null,null),
    (139654,283,null,null,null,null),
    (139655,282,null,null,null,null),
    (139656,261,null,null,null,null),
    (139657,263,null,null,null,null),
    (139658,259,null,null,null,null),
    (139659,255,null,null,null,null),
    (139660,257,null,null,null,null),
    (139662,256,null,null,null,null),
    (139663,254,null,null,null,null),
    (139664,7346,null,null,null,null),
    (139665,7347,null,null,null,null),
    (139666,280,null,null,null,null),
    (139667,350,null,null,null,null),
    (139669,284,null,null,null,null),
    (139670,338,null,null,null,null),
    (139671,321,null,null,null,null),
    (139672,286,null,null,null,null),
    (139673,285,null,null,null,null),
    (139675,281,null,null,null,null),
    (139676,339,null,null,null,null),
    (139677,272,null,null,null,null),
    (139678,297,null,null,null,null),
    (139680,295,null,null,null,null),
    (139681,291,null,null,null,null),
    (139683,301,null,null,null,null),
    (139685,274,null,null,null,null),
    (139686,313,null,null,null,null),
    (139687,7348,null,null,null,null),
    (139688,302,null,null,null,null),
    (139689,260,null,null,null,null),
    (139690,275,null,null,null,null),
    (139691,276,null,null,null,null),
    (139692,305,null,null,null,null),
    (139693,273,null,null,null,null),
    (139694,333,null,null,null,null),
    (139695,311,null,null,null,null),
    (139696,307,null,null,null,null),
    (139697,337,null,null,null,null),
    (139698,303,null,null,null,null),
    (139700,308,null,null,null,null),
    (139701,322,null,null,null,null),
    (139702,310,null,null,null,null),
    (139703,287,null,null,null,null),
    (139704,309,null,null,null,null),
    (139705,271,null,null,null,null),
    (139706,341,null,null,null,null),
    (139707,323,null,null,null,null),
    (139708,304,null,null,null,null),
    (139709,7345,null,null,null,null),
    (139710,312,null,null,null,null),
    (139711,279,null,null,null,null),
    (139713,332,null,null,null,null),
    (139714,327,null,null,null,null),
    (139715,326,null,null,null,null),
    (139716,354,null,null,null,null),
    (139718,325,null,null,null,null),
    (139720,264,null,null,null,null),
    (139721,282,null,null,null,null),
    (139722,299,null,null,null,null),
    (139723,298,null,null,null,null),
    (139724,340,null,null,null,null),
    (139725,283,null,null,null,null),
    (139726,7346,null,null,null,null),
    (139727,280,null,null,null,null),
    (139728,338,null,null,null,null),
    (139729,286,null,null,null,null),
    (139730,281,null,null,null,null),
    (139731,339,null,null,null,null),
    (139732,297,null,null,null,null),
    (139734,291,null,null,null,null),
    (139736,300,null,null,null,null),
    (139738,313,null,null,null,null),
    (139739,273,null,null,null,null),
    (139740,333,null,null,null,null),
    (139741,311,null,null,null,null),
    (139742,307,null,null,null,null),
    (139743,337,null,null,null,null),
    (139744,303,null,null,null,null),
    (139745,322,null,null,null,null),
    (139746,310,null,null,null,null),
    (139747,341,null,null,null,null),
    (139748,304,null,null,null,null),
    (139749,312,null,null,null,null),
    (139753,326,null,null,null,null),
    (145233,1395,null,null,null,null),
    (145234,1400,null,null,null,null),
    (145235,1401,null,null,null,null),
    (145236,7522,null,null,null,null),
    (145239,1387,null,null,null,null),
    (145241,1391,null,null,null,null),
    (145242,1397,null,null,null,null),
    (145243,1396,null,null,null,null),
    (145293,1412,null,null,null,null),
    (145294,1413,null,null,null,null),
    (145298,1395,null,null,null,null),
    (145299,1422,null,null,null,null),
    (145300,1386,null,null,null,null),
    (145303,1384,null,null,null,null),
    (145304,1421,null,null,null,null),
    (145305,1399,null,null,null,null),
    (145306,7523,null,null,null,null),
    (145307,1415,null,null,null,null),
    (145308,1401,null,null,null,null),
    (145309,7522,null,null,null,null),
    (145311,1405,null,null,null,null),
    (145312,1393,null,null,null,null),
    (145314,1385,null,null,null,null),
    (145316,1387,null,null,null,null),
    (145317,1411,null,null,null,null),
    (145318,1392,null,null,null,null),
    (145319,1418,null,null,null,null),
    (145321,1419,null,null,null,null),
    (145323,1406,null,null,null,null),
    (145324,1420,null,null,null,null),
    (145326,1391,null,null,null,null),
    (145327,1389,null,null,null,null),
    (145328,1397,null,null,null,null),
    (145329,1396,null,null,null,null),
    (145330,1404,null,null,null,null),
    (145332,1412,null,null,null,null),
    (145333,1386,null,null,null,null),
    (145335,1399,null,null,null,null),
    (145336,7523,null,null,null,null),
    (145337,1401,null,null,null,null),
    (145341,1411,null,null,null,null),
    (145342,1387,null,null,null,null),
    (145343,1418,null,null,null,null),
    (145344,1389,null,null,null,null),
    (145345,1404,null,null,null,null),
    (145346,1412,null,null,null,null),
    (145348,1422,null,null,null,null),
    (145349,1421,null,null,null,null),
    (145350,1399,null,null,null,null),
    (145351,1401,null,null,null,null),
    (145352,1405,null,null,null,null),
    (145353,1411,null,null,null,null),
    (145354,1418,null,null,null,null),
    (145355,1419,null,null,null,null),
    (145357,1406,null,null,null,null),
    (145358,1420,null,null,null,null),
    (145360,1396,null,null,null,null),
    (145361,1404,null,null,null,null),
    (161670,4098,null,null,null,null),
    (161672,4095,null,null,null,null),
    (161674,8926,null,null,null,null),
    (161676,8928,null,null,null,null),
    (161667,4094,null,null,null,null),
    (139719,7344,1,8,8,6),
    (145276,1382,1,10,10,7),
    (145280,1398,2,14,7,7),
    (145334,1390,1,0,0,7),
    (145340,1382,1,0,0,7);
    IF (SELECT count(*) FROM revised v JOIN public.admission_results r ON r.result_id=v.rid
        AND r.recruitment_unit_id=v.uid AND r.admission_year=2026
        LEFT JOIN cited c ON c.k=v.k WHERE (c.k IS NULL OR r.university_id=c.school)
          AND (r.recruitment_count,r.applicant_count,r.competition_rate) IS DISTINCT FROM (v.q,v.n,v.rate)) <> 331
        OR EXISTS (SELECT 1 FROM revised v JOIN public.admission_metrics m ON m.result_id=v.rid WHERE v.n IS NULL)
    THEN RAISE EXCEPTION 'Review revised records'; END IF;

    -- Omit zero-quota carryovers and additional recruitment without a supported round.
    CREATE TEMP TABLE added(k int REFERENCES cited(k), uid bigint, cat text, sn text, grp text, q int, n int,
        rate numeric, av numeric, low numeric, rid bigint) ON COMMIT DROP;
    INSERT INTO added(k,uid,cat,sn,grp,q,n,rate,av,low) VALUES
    (1,11131,'정원외','대졸전형','수시1차 · 주간',3,35,11.67,95.87,94.6),
    (1,11133,'정원외','대졸전형','수시1차 · 주간',3,0,0,null,null),
    (1,11136,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11134,'정원외','대졸전형','수시1차 · 주간',4,1,0.25,83.2,83.2),
    (1,11135,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11137,'정원외','대졸전형','수시1차 · 주간',1,1,1,null,null),
    (1,11132,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11138,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11140,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11141,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11139,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11143,'정원외','대졸전형','수시1차 · 주간',1,1,1,84.26,84.26),
    (1,11144,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11142,'정원외','대졸전형','수시1차 · 주간',2,0,0,null,null),
    (1,11145,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11128,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11126,'정원외','대졸전형','수시1차 · 주간',2,1,0.5,86.63,86.63),
    (1,11151,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11146,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11149,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11147,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11148,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (1,11150,'정원외','대졸전형','수시1차 · 주간',1,0,0,null,null),
    (2,11131,'정원외','대졸전형','수시2차 · 주간',1,14,14,91.26,91.26),
    (2,11133,'정원외','대졸전형','수시2차 · 주간',1,2,2,80.81,78.24),
    (2,11136,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11134,'정원외','대졸전형','수시2차 · 주간',2,4,2,83.46,76.1),
    (2,11135,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11137,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11132,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11138,'정원외','대졸전형','수시2차 · 주간',1,1,1,null,null),
    (2,11140,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11141,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11139,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11143,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11144,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11142,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11145,'정원외','대졸전형','수시2차 · 주간',1,1,1,null,null),
    (2,11128,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11126,'정원외','대졸전형','수시2차 · 주간',2,0,0,null,null),
    (2,11146,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11149,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11147,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (2,11148,'정원외','대졸전형','수시2차 · 주간',1,1,1,88.6,88.6),
    (2,11150,'정원외','대졸전형','수시2차 · 주간',1,0,0,null,null),
    (3,11131,'정원외','대졸전형','정시모집 · 주간',1,7,7,85.94,85.94),
    (3,11146,'특별전형','대학자체','정시모집 · 주간',1,0,0,null,null),
    (4,4106,'실기','다군 예체능전형','',5,46,9.2,null,null),
    (4,4098,'실기','다군 예체능전형','',12,230,19.2,null,null),
    (4,4097,'실기','나군 예체능전형','',12,201,16.8,null,null),
    (5,null,'정원내','일반전형','수시1차',82,711,8.67,null,null),
    (5,null,'정원내','일반전형','수시2차',34,304,8.94,null,null),
    (5,null,'정원내','일반전형','정시모집',25,291,11.64,null,null),
    (5,null,'정원내','지역고교','수시1차',35,158,4.51,null,null),
    (5,null,'정원내','지역고교','수시2차',18,65,3.61,null,null),
    (5,null,'정원내','지역고교','정시모집',3,8,2.67,null,null),
    (5,null,'정원내','간호조무사전형','수시1차',5,27,5.4,null,null),
    (5,null,'정원내','간호조무사전형','수시2차',12,22,1.83,null,null),
    (5,null,'정원내','간호조무사전형','정시모집',2,8,4,null,null),
    (5,null,'정원내','특성화고전형','수시1차',5,36,7.2,null,null),
    (5,null,'정원외','전문대졸이상자전형','수시1차',35,52,1.49,null,null),
    (5,null,'정원외','전문대졸이상자전형','수시2차',25,35,1.4,null,null),
    (5,null,'정원외','전문대졸이상자전형','정시모집',35,29,0.83,null,null),
    (5,null,'정원외','농어촌출신자전형','수시1차',6,24,4,null,null),
    (5,null,'정원외','농어촌출신자전형','정시모집',1,5,5,null,null),
    (5,null,'정원외','기초생활수급권자전형','수시1차',6,38,6.33,null,null),
    (5,null,'정원외','기초생활수급권자전형','정시모집',1,4,4,null,null),
    (5,null,'정원외','만학도및성인재직자전형','수시1차',8,32,4,null,null),
    (5,null,'정원외','만학도및성인재직자전형','수시2차',3,16,5.33,null,null),
    (5,null,'정원외','만학도및성인재직자전형','정시모집',1,9,9,null,null);

    INSERT INTO public.recruitment_units(name,college_name,is_active,campus_id,university_id)
    VALUES ('간호학과','',true,NULL,69);
    UPDATE added SET uid=(SELECT recruitment_unit_id FROM public.recruitment_units
        WHERE university_id=69 AND name='간호학과') WHERE k=5;
    IF (SELECT count(*) FROM added a JOIN cited c USING(k)
        JOIN public.recruitment_units u ON u.recruitment_unit_id=a.uid AND u.university_id=c.school
        WHERE a.q>0 AND a.n>=0 AND abs(a.rate-a.n::numeric/a.q)<=0.05) <> 70
    THEN RAISE EXCEPTION 'Check department, quota and admission phase'; END IF;

    INSERT INTO public.admission_sources(source_type,source_url,document_title,collected_at,checksum,university_id,admission_year)
        SELECT 'UNIVERSITY',link,label,now(),encode(sha256(convert_to(link||'2026','UTF8')),'hex'),school,2026
        FROM cited c WHERE NOT EXISTS(SELECT 1 FROM public.admission_sources s
            WHERE s.admission_year=2026 AND s.university_id=c.school AND s.source_url=c.link AND s.source_type='UNIVERSITY');
    UPDATE cited c SET sid=(SELECT source_id FROM public.admission_sources s
        WHERE s.admission_year=2026 AND s.university_id=c.school AND s.source_url=c.link AND s.source_type='UNIVERSITY');

    UPDATE public.admission_results r
        SET recruitment_count=v.q, applicant_count=v.n, competition_rate=v.rate, source_id=coalesce(c.sid,r.source_id)
    FROM revised v LEFT JOIN cited c USING(k) WHERE r.result_id=v.rid AND r.admission_year=2026;
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected<>331 THEN RAISE EXCEPTION 'Unexpected number of corrected rows'; END IF;

    WITH fresh AS (
        INSERT INTO public.admission_results(university_id,recruitment_unit_id,admission_year,admission_phase,
            selection_category,selection_name,recruitment_group,source_id,recruitment_count,applicant_count,competition_rate)
        SELECT c.school,a.uid,2026,CASE WHEN a.grp LIKE '수시%' THEN 'SUSI' ELSE 'JEONGSI' END,
            a.cat,a.sn,a.grp,c.sid,a.q,a.n,a.rate
        FROM added a JOIN cited c USING(k)
        RETURNING result_id,recruitment_unit_id,selection_category,selection_name,recruitment_group
    )
    UPDATE added a SET rid=f.result_id FROM fresh f
        WHERE f.recruitment_unit_id=a.uid AND f.selection_category=a.cat AND f.selection_name=a.sn AND f.recruitment_group=a.grp;
    IF (SELECT count(DISTINCT rid) FROM added)<>70 THEN RAISE EXCEPTION 'Invalid new row mapping'; END IF;

    UPDATE public.admission_metrics SET value=5.56
    WHERE result_id=190635 AND metric_code='COLLEGE_STUDENT_AVERAGE' AND value=5.66;
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected<>1 THEN RAISE EXCEPTION 'Unexpected electricity grade'; END IF;

    -- Copied general-track means are retained on 190606 and 190612. Neither special track received an application.
    DELETE FROM public.admission_metrics m USING revised v
        WHERE m.result_id=v.rid AND v.n=0 AND m.metric_code='STUDENT_GRADE_MEAN' AND m.unit='GRADE'
          AND (m.metric_id,m.result_id,m.value) IN ((589917,190680,6.33),(589918,190691,6.01))
          AND EXISTS(SELECT 1 FROM public.admission_metrics g WHERE g.result_id=CASE v.rid WHEN 190680 THEN 190606 ELSE 190612 END
            AND g.metric_code='COLLEGE_STUDENT_AVERAGE' AND g.value=m.value);
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected<>2 THEN RAISE EXCEPTION 'Check special track means'; END IF;

    -- Published student grades are reference only for practical arts. Separate scores, grades and percentiles.
    INSERT INTO public.admission_metrics(result_id,metric_code,unit,value)
    SELECT f.id,z.code,'등급',z.val FROM (VALUES
    (190614,6.28,8.35),
    (190616,6.04,7.73),
    (190641,6.85,7.96),
    (190643,5.7,6.99),
    (190668,9,9),
    (190670,6.73,7.69),
    (190651,4.6,6.63),
    (190677,6.11,6.7)
    ) AS f(id,av,lo) CROSS JOIN LATERAL (VALUES ('GUIDE_AVERAGE',f.av),('GUIDE_LOW',f.lo)) z(code,val)
    UNION ALL
    SELECT f.id,z.code,'점',z.val FROM (VALUES (190651,275.9,252),(190677,153,142)) f(id,av,lo)
        CROSS JOIN LATERAL (VALUES ('OFFICE_CSAT_POINTS_AVG',f.av),('OFFICE_CSAT_POINTS_LOW',f.lo)) z(code,val)
    UNION ALL
    SELECT a.rid,z.code,'점',z.val FROM added a
        CROSS JOIN LATERAL (VALUES ('GRAD_AVERAGE',a.av),('GRAD_LOW',a.low)) z(code,val)
    WHERE a.sn='대졸전형' AND z.val IS NOT NULL;
    GET DIAGNOSTICS affected = ROW_COUNT;
    IF affected<>38 THEN RAISE EXCEPTION 'Check published score rows'; END IF;
    IF EXISTS(SELECT 1 FROM revised v JOIN public.admission_results r ON r.result_id=v.rid
            WHERE (r.recruitment_count,r.applicant_count,r.competition_rate) IS DISTINCT FROM (v.q,v.n,v.rate))
        OR (SELECT count(*) FROM added a JOIN public.admission_results r ON r.result_id=a.rid
            JOIN cited c ON c.sid=r.source_id AND c.school=r.university_id
            WHERE r.admission_year=2026 AND (r.recruitment_count,r.applicant_count,r.competition_rate)=(a.q,a.n,a.rate))<>70
    THEN RAISE EXCEPTION 'Admissions postcondition failed'; END IF;
END
$admissions$;
