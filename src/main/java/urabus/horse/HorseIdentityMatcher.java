package urabus.horse;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.*;

/** Deterministic, reversible matching of source aliases, never mutating original horse IDs. */
final class HorseIdentityMatcher {
    record Profile(String key,String name,Integer birthYear,String sex,Boolean overseas,
                   LocalDate first,LocalDate last,String jraId,String narId){
        Profile{
            if(birthYear!=null&&(birthYear<1800||birthYear>LocalDate.now().getYear()+1))birthYear=null;
            if(first==null)first=last;
            if(last==null)last=first;
        }
    }
    static String name(String value){
        return Normalizer.normalize(Objects.toString(value,""),Normalizer.Form.NFKC).strip()
            .replaceAll("[\\s\\p{Z}]+"," ").toLowerCase(Locale.ROOT);
    }
    static String sex(String value){
        String n=name(value);
        return switch(n){
            case "牡","牡馬","オス","雄","m","male","c","colt","h","horse","stallion","1" -> "牡";
            case "牝","牝馬","メス","雌","f","female","filly","mare","2" -> "牝";
            case "せん","セン","騸","騸馬","せん馬","セン馬","g","gelding","3" -> "セン";
            default -> null;
        };
    }
    private static boolean female(String sex){return "牝".equals(sex);}
    private static boolean conflict(String a,String b){return a!=null&&b!=null&&!a.equals(b);}
    static boolean compatible(Profile a,Profile b){
        if(name(a.name()).isBlank()||!name(a.name()).equals(name(b.name())))return false;
        if(a.overseas()!=null&&b.overseas()!=null&&!a.overseas().equals(b.overseas()))return false;
        if(conflict(a.jraId(),b.jraId())||conflict(a.narId(),b.narId()))return false;
        String sa=sex(a.sex()),sb=sex(b.sex());
        if(sa!=null&&sb!=null&&female(sa)!=female(sb))return false;
        if(a.birthYear()!=null&&b.birthYear()!=null&&Math.abs((long)a.birthYear()-b.birthYear())>=7)return false;
        if(a.last()!=null&&b.first()!=null&&!b.first().isBefore(a.last().plusYears(7)))return false;
        if(b.last()!=null&&a.first()!=null&&!a.first().isBefore(b.last().plusYears(7)))return false;
        if(a.birthYear()!=null&&b.last()!=null&&b.last().getYear()<a.birthYear())return false;
        if(b.birthYear()!=null&&a.last()!=null&&a.last().getYear()<b.birthYear())return false;
        // Missing dates alone are not evidence of identity. Use a recorded birth or race period in both.
        boolean aDated=a.birthYear()!=null||a.first()!=null||a.last()!=null;
        boolean bDated=b.birthYear()!=null||b.first()!=null||b.last()!=null;
        if(!aDated||!bDated)return false;
        // When just one birth year is known, a wholly undated counterpart must not be attached.
        if(a.birthYear()!=null&&b.birthYear()==null&&b.first()==null&&b.last()==null)return false;
        if(b.birthYear()!=null&&a.birthYear()==null&&a.first()==null&&a.last()==null)return false;
        // If the only known dates are a birth and an observed career, avoid attaching a remote generation.
        if(a.birthYear()!=null&&b.birthYear()==null&&b.first()!=null&&b.first().getYear()-a.birthYear()>=9 && a.last()==null)return false;
        if(b.birthYear()!=null&&a.birthYear()==null&&a.first()!=null&&a.first().getYear()-b.birthYear()>=9 && b.last()==null)return false;
        return true;
    }
    static Map<String,String> match(Collection<Profile> input){
        Map<String,List<Profile>> byName=new TreeMap<>();
        for(var p:input)byName.computeIfAbsent(name(p.name()),k->new ArrayList<>()).add(p);
        Map<String,String> result=new LinkedHashMap<>();
        for(var candidates:byName.values()){
            // Dated and sex-known profiles first, then chronological order. Pairwise checks prevent
            // 2010 -> 2016 -> 2022 from ever joining into a single 12-year-spanning group.
            candidates.sort(Comparator.comparing((Profile p)->p.birthYear()==null)
                .thenComparing(p->p.jraId()==null&&p.narId()==null)
                .thenComparing(p->sex(p.sex())==null).thenComparing(p->p.overseas()==null)
                .thenComparing(p->p.birthYear()==null?(p.first()==null?9999:p.first().getYear()):p.birthYear())
                .thenComparing(Profile::key));
            List<List<Profile>> groups=new ArrayList<>();
            for(var p:candidates){
                var matches=groups.stream().filter(g->g.stream().allMatch(x->compatible(p,x))).toList();
                if(matches.size()==1)matches.getFirst().add(p);
                else{var newGroup=new ArrayList<Profile>();newGroup.add(p);groups.add(newGroup);}
            }
            for(var group:groups){
                String key=group.stream().map(Profile::key)
                    .min(Comparator.comparing((String k)->!k.startsWith("H:")).thenComparing(Comparator.naturalOrder())).orElseThrow();
                for(var p:group)result.put(p.key(),key);
            }
        }
        return result;
    }
}
