package org.example;

import com.google.api.gax.rpc.NotFoundException;
import com.google.cloud.bigtable.admin.v2.BigtableTableAdminClient;
import com.google.cloud.bigtable.admin.v2.BigtableTableAdminSettings;
import com.google.cloud.bigtable.admin.v2.models.CreateTableRequest;
import com.google.cloud.bigtable.data.v2.BigtableDataClient;
import com.google.cloud.bigtable.data.v2.BigtableDataSettings;
import com.google.cloud.bigtable.data.v2.models.Query;
import com.google.cloud.bigtable.data.v2.models.Row;
import com.google.cloud.bigtable.data.v2.models.RowCell;
import com.google.cloud.bigtable.data.v2.models.RowMutation;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;

public class Bigtable {
    public final String projectId = "bda4-project";
    public final String instanceId = "assignment4-instance";
    public final String COLUMN_FAMILY = "sensor";
    public final String tableId = "weather";
    public BigtableDataClient dataClient;
    public BigtableTableAdminClient adminClient;

    public static void main(String[] args) throws Exception {
        Bigtable testbt = new Bigtable();
        testbt.run();
    }

    public void connect() throws IOException {
        // Use settings builder so the client picks up emulator env var correctly
        BigtableDataSettings dataSettings = BigtableDataSettings.newBuilder()
                .setProjectId(projectId)
                .setInstanceId(instanceId)
                .build();
        dataClient = BigtableDataClient.create(dataSettings);

        BigtableTableAdminSettings adminSettings = BigtableTableAdminSettings.newBuilder()
                .setProjectId(projectId)
                .setInstanceId(instanceId)
                .build();
        adminClient = BigtableTableAdminClient.create(adminSettings);

        System.out.println("Connected to Bigtable (project=" + projectId + ", instance=" + instanceId + ")");
    }

    public void run() throws Exception {
        connect();
        deleteTable();
        createTable();
        loadData();
        int temp = query1();
        System.out.println("Temperature (YVR 2022-10-01 10AM): " + temp);
        int windspeed = query2();
        System.out.println("Max Windspeed (PDX Sep 2022): " + windspeed);
        ArrayList<Object[]> data = query3();
        StringBuilder buf = new StringBuilder();
        for (Object[] vals : data) {
            for (Object v : vals) buf.append(v).append(" ");
            buf.append("\n");
        }
        System.out.println(buf);
        temp = query4();
        System.out.println("Max Summer Temperature: " + temp);
        // keep table for inspection or uncomment next line to remove
        // deleteTable();
        close();
    }

    public void close() {
        if (dataClient != null) dataClient.close();
        if (adminClient != null) adminClient.close();
        System.out.println("Closed clients.");
    }

    public void createTable() {
        try {
            // adminClient.getTable throws NotFoundException if missing
            try {
                adminClient.getTable(tableId);
                System.out.println("Table already exists: " + tableId);
            } catch (NotFoundException nfe) {
                adminClient.createTable(CreateTableRequest.of(tableId).addFamily(COLUMN_FAMILY));
                System.out.println("Table created: " + tableId);
            }
        } catch (Exception e) {
            System.err.println("Error while creating table:");
            e.printStackTrace();
        }
    }

    public void loadData() throws Exception {
        String[] files = {
            "data/vancouver.csv",
            "data/portland.csv",
            "data/seatac.csv"
        };  
        String[] stations = {"YVR", "PDX", "SEA"};

        for (int idx = 0; idx < files.length; idx++) {
            String file = files[idx];
            String station = stations[idx];
            System.out.println("Loading data for " + station + " from " + file);
            int rowsInserted = 0;
            try (BufferedReader br = new BufferedReader(new FileReader(file))) {
                String line;
                // try to skip header safely
                boolean headerSkipped = false;
                String lastDateHour = "";
                while ((line = br.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    // skip header line heuristically
                    if (!headerSkipped) {
                        String low = line.toLowerCase();
                        if (low.contains("date") && low.contains("temp") || low.contains("station")) {
                            headerSkipped = true;
                            continue;
                        }
                    }
                    headerSkipped = true;

                    String[] parts = line.split(",", -1);
                    if (parts.length < 9) continue; // skip malformed

                    String date = parts[1].trim(); // expecting YYYY-MM-DD
                    String time = parts[2].trim(); // expecting HH:MM
                    String hour = "00";
                    if (time.contains(":")) {
                        try {
                            int h = Integer.parseInt(time.split(":")[0].trim());
                            hour = String.format("%02d", h);
                        } catch (NumberFormatException ignored) {}
                    } else {
                        hour = time.length() == 1 ? "0" + time : time;
                    }

                    String dateHour = date + "-" + hour;
                    if (dateHour.equals(lastDateHour)) continue; // keep first row in the hour
                    lastDateHour = dateHour;

                    String rowKey = station + "-" + date + "-" + hour;

                    String temp = parts[3].trim();
                    String dew = parts[4].trim();
                    String relhum = parts[5].trim();
                    String speed = parts[6].trim();
                    String gust = parts[7].trim();
                    String pressure = parts[8].trim();

                    RowMutation rm = RowMutation.create(tableId, rowKey)
                            .setCell(COLUMN_FAMILY, "Temperature", temp)
                            .setCell(COLUMN_FAMILY, "Dewpoint", dew)
                            .setCell(COLUMN_FAMILY, "Relhum", relhum)
                            .setCell(COLUMN_FAMILY, "Speed", speed)
                            .setCell(COLUMN_FAMILY, "Gust", gust)
                            .setCell(COLUMN_FAMILY, "Pressure", pressure);

                    dataClient.mutateRow(rm);
                    rowsInserted++;
                }
                System.out.println("Loaded rows from " + file + ": " + rowsInserted);
            } catch (IOException ioe) {
                System.err.println("Failed to read file " + file + ": " + ioe.getMessage());
            } catch (Exception e) {
                System.err.println("Error inserting rows from " + file);
                e.printStackTrace();
            }
        }
    }

    public int query1() throws Exception {
        System.out.println("================== Query 1 ==================");
        String rowKey = "YVR-2022-10-01-10";
        Row row = dataClient.readRow(tableId, rowKey);
        if (row != null) {
            for (RowCell cell : row.getCells()) {
                if ("Temperature".equals(cell.getQualifier().toStringUtf8())) {
                    String val = cell.getValue().toStringUtf8().trim();
                    try {
                        return Integer.parseInt(val);
                    } catch (NumberFormatException nfe) {
                        // could be decimal or missing; try rounding
                        try { return (int)Math.round(Double.parseDouble(val)); } catch (Exception e) {}
                    }
                }
            }
        } else {
            System.out.println("Row not found: " + rowKey);
        }
        return -999;
    }

    public int query2() throws Exception {
        System.out.println("================== Query 2 ==================");
        int maxWind = Integer.MIN_VALUE;
        String prefix = "PDX-2022-09-";
        // Query.create(tableId).prefix(prefix) is iterable
        for (Row row : dataClient.readRows(Query.create(tableId).prefix(prefix))) {
            for (RowCell cell : row.getCells()) {
                if ("Speed".equals(cell.getQualifier().toStringUtf8())) {
                    String v = cell.getValue().toStringUtf8().trim();
                    try {
                        int ws = (int)Math.round(Double.parseDouble(v));
                        if (ws > maxWind) maxWind = ws;
                    } catch (NumberFormatException ignore) {}
                }
            }
        }
        return maxWind == Integer.MIN_VALUE ? -999 : maxWind;
    }

    public ArrayList<Object[]> query3() throws Exception {
        System.out.println("================== Query 3 ==================");
        ArrayList<Object[]> data = new ArrayList<>();
        String prefix = "SEA-2022-10-02-";
        for (Row row : dataClient.readRows(Query.create(tableId).prefix(prefix))) {
            String[] keyParts = row.getKey().toStringUtf8().split("-");
            String hour = keyParts.length >= 4 ? keyParts[3] : "";
            String temp = "", dew = "", hum = "", wind = "", pres = "";
            for (RowCell cell : row.getCells()) {
                switch (cell.getQualifier().toStringUtf8()) {
                    case "Temperature": temp = cell.getValue().toStringUtf8(); break;
                    case "Dewpoint": dew = cell.getValue().toStringUtf8(); break;
                    case "Relhum": hum = cell.getValue().toStringUtf8(); break;
                    case "Speed": wind = cell.getValue().toStringUtf8(); break;
                    case "Pressure": pres = cell.getValue().toStringUtf8(); break;
                }
            }
            data.add(new Object[]{"2022-10-02", hour, temp, dew, hum, wind, pres});
        }
        return data;
    }

    public int query4() throws Exception {
        System.out.println("================== Query 4 ==================");
        int maxTemp = Integer.MIN_VALUE;
        String[] months = {"07", "08"};
        for (String station : new String[]{"YVR", "SEA", "PDX"}) {
            for (String mo : months) {
                String prefix = station + "-2022-" + mo + "-";
                for (Row row : dataClient.readRows(Query.create(tableId).prefix(prefix))) {
                    for (RowCell cell : row.getCells()) {
                        if ("Temperature".equals(cell.getQualifier().toStringUtf8())) {
                            String v = cell.getValue().toStringUtf8().trim();
                            try {
                                int t = (int)Math.round(Double.parseDouble(v));
                                if (t > maxTemp) maxTemp = t;
                            } catch (NumberFormatException ignore) {}
                        }
                    }
                }
            }
        }
        return maxTemp == Integer.MIN_VALUE ? -999 : maxTemp;
    }

    public void deleteTable() {
        System.out.println("\nDeleting table: " + tableId);
        try {
            adminClient.deleteTable(tableId);
            System.out.printf("Table %s deleted successfully%n", tableId);
        } catch (NotFoundException e) {
            System.err.println("Table does not exist: " + e.getMessage());
        } catch (Exception e) {
            System.err.println("Error deleting table:");
            e.printStackTrace();
        }
    }
}
