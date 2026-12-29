import java.nio.file.*;
import java.sql.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import java.math.BigDecimal;

/** Offline, deterministic inputs only. Does not know the application DB URL or credentials. */
public final class BuildArchive {
    static final String SCHEMA = """
        CREATE TABLE results(
        rid bigint primary key, school_id bigint not null, school varchar not null,
        dept varchar not null, campus varchar not null, phase varchar not null,
        category varchar not null, selection varchar not null, grp varchar not null,
        quota int, ratio decimal(10,3), applicants int, origin varchar not null,
        url varchar not null, locator varchar not null, scores varchar not null, units varchar not null,
        unit_id bigint not null, dept_key varchar not null, college boolean not null, terms varchar not null,
        unique(school_id,dept_key,campus,phase,category,selection,grp))
        """;

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[1]).toAbsolutePath();
        Files.createDirectories(out);
        Files.deleteIfExists(out.resolve("scores25.mv.db"));
        var mapper = new ObjectMapper();
        var units = new HashMap<String,Long>();
        long row = 0, metrics = 0;
        try (var db = DriverManager.getConnection("jdbc:h2:file:" + out.resolve("scores25") + ";COMPRESS=TRUE", "sa", "");
             var ddl = db.createStatement();
             var files = Files.list(Path.of(args[0]))) {
            ddl.execute(SCHEMA);
            db.setAutoCommit(false);
            try (var insert = db.prepareStatement("insert into results values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (Path file : files.filter(p -> p.toString().endsWith(".tsv")).sorted().toList()) {
                    try (var reader = Files.newBufferedReader(file)) {
                        if (!reader.readLine().equals("uid\tschool\tunit\tcampus\tphase\ttrack\tname\tgroup\tquota\tratio\tapplicants\ttype\turl\tlocator\tmetrics\tunits")) throw new IllegalArgumentException(file.toString());
                        String line;
                        while ((line = reader.readLine()) != null) {
                            var c = line.split("\t",-1);
                            if (c.length!=16 || !c[12].startsWith("https://") || c[2].isBlank() ||
                                    !Set.of("SUSI","JEONGSI").contains(c[4]) || c[13].isBlank())
                                throw new IllegalArgumentException("Invalid source: "+line);
                            var grades = mapper.readValue(c[14], new TypeReference<Map<String,BigDecimal>>(){});
                            var labels = mapper.readValue(c[15], new TypeReference<Map<String,String>>(){});
                            if (grades.isEmpty() || !grades.keySet().equals(labels.keySet())) throw new IllegalArgumentException(line);
                            for (var e : grades.entrySet()) {
                                double v = e.getValue().doubleValue();
                                boolean ok = switch(labels.get(e.getKey())) {
                                    case "등급" -> v>=1 && v<=9;
                                    case "백분위" -> v>0 && v<=100;
                                    case "점" -> v>0 && v<1000000;
                                    default -> false;
                                };
                                if (!ok) throw new IllegalArgumentException(line);
                                metrics++;
                            }
                            var dept = c[2].replaceAll("(?U)\\s+", "");
                            var key = c[0] + "|" + dept + "|" + c[3];
                            long unit = units.computeIfAbsent(key, k -> 2025000000L + units.size() + 1);
                            insert.setLong(1, 2025100000L + ++row);
                            for (int j=0;j<16;j++) insert.setString(j+2, j>=8 && j<=10 && c[j].isEmpty() ? null : c[j]);
                            insert.setLong(18,unit);
                            insert.setString(19,dept);
                            insert.setBoolean(20,grades.keySet().stream().anyMatch(k -> k.startsWith("COLLEGE_")));
                            insert.setString(21,String.join(" ",c[1],c[2],c[3],c[5],c[6],c[7]).toLowerCase(Locale.ROOT));
                            insert.addBatch();
                            if(row%500==0) insert.executeBatch();
                        }
                    }
                }
                insert.executeBatch();
            }
            if(row < 24000 || metrics < 85000) throw new IllegalStateException("Incomplete 2025 snapshot");
            ddl.execute("create index archive_by_unit on results(unit_id)");
            ddl.execute("create index archive_by_name on results(school,phase,category,selection,dept,rid)");
            db.commit();
            System.out.printf("2025: %,d rows / %,d unit IDs / %,d metrics%n", row, units.size(), metrics);
            ddl.execute("shutdown compact");
        }
    }
}