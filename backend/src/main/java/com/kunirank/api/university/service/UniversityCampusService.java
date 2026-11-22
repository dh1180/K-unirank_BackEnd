package com.kunirank.api.university.service;

import com.kunirank.api.university.entity.University;
import com.kunirank.api.university.repository.UniversityRepository;
import com.kunirank.api.university.repository.UniversityCampusRepository;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class UniversityCampusService {
    public record Location(String key,Long universityId,String universityName,String label,String address,String region,String sourceUrl) {}
    private record Candidate(University owner,String label,String address,String region,String sourceUrl,int priority) {}
    private static final Pattern FAMILY=Pattern.compile("^(.+?(?:대학교|대학))(?=$|[\\s(（])");
    private static final Pattern ROAD=Pattern.compile("([가-힣A-Za-z0-9·]+(?:대로|로|길))\\s*(\\d+(?:-\\d+)?)");
    private final UniversityRepository universities;
    private final UniversityCampusRepository campuses;
    public UniversityCampusService(UniversityRepository universities,UniversityCampusRepository campuses) {
        this.universities=universities;this.campuses=campuses;
    }
    public static String family(String name) {
        var match=FAMILY.matcher(Normalizer.normalize(name,Normalizer.Form.NFKC).strip());
        return match.find()?match.group(1):name.strip();
    }
    private static String clean(String text){return text==null?"":text.strip();}
    private static boolean descriptive(String label){return !clean(label).isEmpty()&&!label.matches("(?:제?\\d+캠퍼스|본교|분교|본캠퍼스)");}
    /** Road identity ignores department/floor notes and administrative district renames. */
    public static String addressKey(String address) {
        String text=Normalizer.normalize(clean(address),Normalizer.Form.NFKC).replaceAll("\\([^)]*\\)|\\[[^]]*\\]","").replaceAll("^\\s*\\d{5}\\s*","");
        var road=ROAD.matcher(text);
        if(road.find()) {
            String prefix=text.substring(0,road.start()).strip();
            // A road and house number identify the same location even if 읍/면/구 changed.
            String[] parts=prefix.split("\\s+");
            String province=parts.length>0?parts[0]:"";
            province=switch(province) {
                case "서울","서울시"->"서울특별시";case "경기"->"경기도";
                case "강원","강원도"->"강원특별자치도";case "전북","전라북도"->"전북특별자치도";
                case "경북"->"경상북도";case "경남"->"경상남도";case "충북"->"충청북도";case "충남"->"충청남도";
                case "전남"->"전라남도";case "제주","제주도"->"제주특별자치도";
                case "부산","대구","대전","광주","인천","울산"->province+"광역시";default->province;
            };
            String city=Arrays.stream(parts).skip(1).filter(p->p.endsWith("시")||p.endsWith("군")).findFirst().orElse("");
            if(province.equals("전남광주특별광역시"))province=city.isEmpty()?"광주광역시":"전라남도";
            return province+city+road.group(1)+road.group(2);
        }
        return text.replaceAll("\\s+","");
    }
    public List<Location> locations(University current) {
        String root=family(current.getName());
        var relatives=universities.findByActiveTrueAndNameStartingWithOrderByNameAsc(root).stream()
                .filter(u->family(u.getName()).equals(root)).toList();
        var candidates=new ArrayList<Candidate>();
        for(var u:relatives)if(!clean(u.getAddress()).isEmpty())candidates.add(new Candidate(u,"",u.getAddress(),u.getRegion(),null,1));
        var stored=campuses.findByUniversityIdIn(relatives.stream().map(University::getId).toList());
        var authoritative=new HashSet<Long>();
        stored.stream().filter(c->!clean(c.getAddress()).isEmpty() && Set.of("ADIGA","CAREER_NET").contains(clean(c.getSource())))
                .forEach(c->authoritative.add(c.getUniversity().getId()));
        stored.stream().sorted(Comparator.comparing(c->c.getId(),Comparator.reverseOrder())).forEach(c->{
            if(clean(c.getAddress()).isEmpty() || ("LEGACY_SQLITE".equals(c.getSource()) && authoritative.contains(c.getUniversity().getId())))return;
            for(String address:c.getAddress().split("/"))if(!clean(address).isEmpty())
                candidates.add(new Candidate(c.getUniversity(),c.getName(),address.strip(),c.getRegion(),null,"ADIGA".equals(c.getSource())?3:2));
        });
        if(root.equals("강원대학교"))addKangwon(candidates,current,relatives);
        var grouped=new LinkedHashMap<String,List<Candidate>>();
        candidates.forEach(c->grouped.computeIfAbsent(addressKey(c.address()),k->new ArrayList<>()).add(c));
        var result=new ArrayList<Location>();
        grouped.forEach((key,group)->{
            var best=group.stream().max(Comparator.comparingInt(Candidate::priority)).orElseThrow();
            var target=relatives.stream().filter(u->!clean(u.getAddress()).isEmpty()&&addressKey(u.getAddress()).equals(key)).findFirst().orElse(best.owner());
            String label=group.stream().filter(c->descriptive(c.label())).max(Comparator.comparingInt(Candidate::priority)).map(Candidate::label).orElse("");
            if(label.isEmpty() && !target.getName().equals(root))label=target.getName().substring(root.length()).strip();
            if(label.isEmpty())label=group.stream().map(Candidate::label).filter(s->!clean(s).isEmpty()).findFirst().orElse("등록 소재지");
            String stableKey="campus-"+Integer.toUnsignedString(key.hashCode(),36);
            result.add(new Location(stableKey,target.getId(),target.getName(),label,best.address(),best.region(),best.sourceUrl()));
        });
        return result.stream().sorted(Comparator.<Location,Boolean>comparing(c->!c.universityId().equals(current.getId()))
                .thenComparing(c->!addressKey(c.address()).equals(addressKey(current.getAddress())))
                .thenComparing(Location::universityName).thenComparing(Location::label).thenComparing(Location::address)).toList();
    }
    private static void addKangwon(List<Candidate> candidates,University current,List<University> relatives) {
        var owner=relatives.stream().filter(u->u.getName().equals("강원대학교")).findFirst().orElse(current);
        String source="https://itservice.kangwon.ac.kr/itservice/conts/698/web.do";
        candidates.add(new Candidate(owner,"춘천캠퍼스","강원특별자치도 춘천시 강원대학길 1","강원특별자치도",source,4));
        candidates.add(new Candidate(owner,"강릉캠퍼스","강원특별자치도 강릉시 죽헌길 7","강원특별자치도",source,4));
        candidates.add(new Candidate(owner,"원주캠퍼스","강원특별자치도 원주시 흥업면 남원로 150","강원특별자치도",source,4));
        candidates.add(new Candidate(owner,"삼척캠퍼스","강원특별자치도 삼척시 중앙로 346","강원특별자치도",source,4));
        candidates.add(new Candidate(owner,"도계캠퍼스","강원특별자치도 삼척시 도계읍 황조길 346","강원특별자치도","https://cms.kangwon.ac.kr/rad/intro/location.do",4));
    }
}
