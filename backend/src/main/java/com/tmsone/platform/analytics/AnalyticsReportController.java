package com.tmsone.platform.analytics;

import static com.tmsone.platform.analytics.AnalyticsReportJobs.*;
import static com.tmsone.platform.analytics.AnalyticsReports.*;

import com.tmsone.platform.database.DatabaseScope;
import com.tmsone.platform.documents.TmsOnePdf;
import com.tmsone.platform.iam.CurrentUser;
import com.tmsone.platform.settings.GridRules;
import com.tmsone.platform.settings.TenantFeatureFlags;
import com.tmsone.platform.settings.TenantFeatureFlags.Feature;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/tenants/{tenantId}/branches/{branchId}/analytics/reports")
class AnalyticsReportController {
    static final int DOCUMENT_ROWS = 1000;
    private final AnalyticsReports reports;
    private final AnalyticsReportJobs jobs;
    private final AnalyticsReportWorker worker;
    private final TenantFeatureFlags featureFlags;

    AnalyticsReportController(AnalyticsReports reports, AnalyticsReportJobs jobs, AnalyticsReportWorker worker,
                              TenantFeatureFlags featureFlags) {
        this.reports = reports;
        this.jobs = jobs;
        this.worker = worker;
        this.featureFlags = featureFlags;
    }

    @GetMapping
    Map<String,Object> workspace(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId) {
        var scope = reports.scope(user,tenantId,branchId);
        var catalog = reports.catalog(scope);
        return Map.of("currency",scope.currency(),"timezone",scope.zone().getId(),"businessDate",LocalDate.now(scope.zone()),
            "catalog",catalog.stream().map(AnalyticsReportCatalog.Report::metadata).toList(),
            "customers",reports.customers(scope),"vehicles",reports.vehicles(scope),
            "views",jobs.views(scope,catalog),"schedules",jobs.schedules(scope,catalog),"runs",jobs.runs(scope,catalog),
            "exportable",catalog.stream().filter(report -> reports.canExport(scope,report)).map(AnalyticsReportCatalog.Report::id).toList());
    }

    @GetMapping("/registers/{register}")
    GridPage<?> register(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                         @PathVariable String register,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="100") int limit,
                         @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String filterBy,
                         @RequestParam(defaultValue="") String sortBy,@RequestParam(defaultValue="asc") String direction,
                         @RequestParam(defaultValue="en") String locale) {
        validatePage(offset,limit);
        if (!"en".equals(locale) && !"ar".equals(locale)) throw invalid("Choose a supported report language");
        return jobs.register(reports.scope(user,tenantId,branchId),register,offset,limit,
            new GridQuery(q,filterBy,sortBy,direction),"ar".equals(locale));
    }

    @PostMapping("/registers/{register}/grid")
    GridPage<?> registerGrid(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                             @PathVariable String register,@RequestBody GridInput input) {
        var scope = reports.scope(user,tenantId,branchId);
        validatePage(input.firstRow(),input.pageSize());
        return jobs.register(scope,register,input.firstRow(),input.pageSize(),grid(scope,input),input.arabic());
    }

    @PostMapping("/registers/{register}/grid.xlsx")
    ResponseEntity<StreamingResponseBody> registerGridWorkbook(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable String register,@RequestBody GridInput input) {
        var scope = reports.scope(user,tenantId,branchId);
        return gridWorkbook(scope,input,"report-" + register,current -> {
            if (!current.grants().contains("analytics.export")) throw forbidden();
            return jobs.registerGridExport(current,register,grid(current,input),input.arabic(),input.columns());
        });
    }

    @PostMapping("/runs")
    @ResponseStatus(HttpStatus.CREATED)
    RunDetail run(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                  @Valid @RequestBody RunInput input,@RequestParam(defaultValue="1000") int limit) {
        validatePage(0,limit);
        var scope = reports.scope(user,tenantId,branchId);
        UUID id = jobs.queue(scope,input.definition());
        if (!Boolean.TRUE.equals(input.background())) worker.execute(id,false);
        return jobs.run(scope,id,0,limit);
    }

    @GetMapping("/runs/{id}")
    RunDetail result(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                     @PathVariable UUID id,@RequestParam(defaultValue="0") int offset,@RequestParam(defaultValue="1000") int limit,
                     @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String filterBy,
                     @RequestParam(defaultValue="") String sortBy,@RequestParam(defaultValue="asc") String direction) {
        validatePage(offset,limit);
        return jobs.run(reports.scope(user,tenantId,branchId),id,offset,limit,new GridQuery(q,filterBy,sortBy,direction));
    }

    @PostMapping("/runs/{id}/grid")
    RunDetail resultGrid(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                         @PathVariable UUID id,@RequestBody GridInput input) {
        var scope = reports.scope(user,tenantId,branchId);
        validatePage(input.firstRow(),input.pageSize());
        return jobs.run(scope,id,input.firstRow(),input.pageSize(),grid(scope,input));
    }

    @PostMapping("/runs/{id}/grid.xlsx")
    ResponseEntity<StreamingResponseBody> runGridWorkbook(@AuthenticationPrincipal CurrentUser user,
            @PathVariable UUID tenantId,@PathVariable UUID branchId,@PathVariable UUID id,@RequestBody GridInput input) {
        var scope = reports.scope(user,tenantId,branchId);
        featureFlags.requireEnabled(scope.tenant(),Feature.GRID_EXCEL_EXPORT);
        var run = exportable(scope,id);
        return gridWorkbook(scope,input,run.summary().source().toLowerCase(java.util.Locale.ROOT),current ->
            jobs.runGridExport(current,exportable(current,id),grid(current,input),input.columns()));
    }

    @PostMapping("/runs/{id}/retry")
    @ResponseStatus(HttpStatus.CREATED)
    RunDetail retry(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                    @PathVariable UUID id) {
        var scope = reports.scope(user,tenantId,branchId);
        var previous = jobs.runMetadata(scope,id);
        if (!"FAILED".equals(previous.summary().status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Only a failed report can be retried");
        }
        return jobs.run(scope,jobs.queue(scope,previous.definition()));
    }

    @GetMapping("/runs/{id}/csv")
    ResponseEntity<StreamingResponseBody> csv(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                               @PathVariable UUID id,@RequestParam(defaultValue="en") String locale) {
        var scope = reports.scope(user,tenantId,branchId);
        var run = exportable(scope,id);
        StreamingResponseBody csv = output -> DatabaseScope.withBranch(tenantId,branchId,() -> {
            var exportScope = reports.ownerScope(scope.actor(),tenantId,branchId);
            var current = exportable(exportScope,id);
            var columns = current.data().columns();
            var writer = new BufferedWriter(new OutputStreamWriter(output,StandardCharsets.UTF_8));
            try {
                writer.write('\ufeff');
                writeCsv(writer,columns.stream().map(c -> "ar".equals(locale)?c.titleAr():c.title()).toList(),
                    java.util.Collections.nCopies(columns.size(),true));
                var textColumns = columns.stream().map(c -> "TEXT".equals(c.kind())).toList();
                eachRow(exportScope,current,row -> writeCsv(writer,row,textColumns));
                writer.flush();
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
            return null;
        });
        var filename = "tmsOne.ai-" + run.summary().source().toLowerCase(java.util.Locale.ROOT) + ".csv";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv; charset=utf-8")).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename,StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options","nosniff").body(csv);
    }

    @GetMapping("/runs/{id}/pdf")
    ResponseEntity<byte[]> pdf(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                              @PathVariable UUID id,@RequestParam(defaultValue="en") String locale,@RequestParam(defaultValue="0") int offset) {
        var scope = reports.scope(user,tenantId,branchId);
        var run = exportable(scope,id);
        var report = reports.authorized(scope,run.summary().source(),true);
        boolean arabic = "ar".equals(locale);
        String period = run.definition().from() == null ? "" : run.definition().from() + " - " + run.definition().to() + " · ";
        var doc = TmsOnePdf.document(arabic,true,report.title(),report.titleAr(),period + scope.currency());
        var rows = documentRows(scope,run,offset);
        String range = documentRange(run,offset,rows.size());
        if (range!=null) doc.note("Report rows", "صفوف التقرير", range);
        if (run.data().truncated()) doc.note("Archived result limit", "حد النتائج المؤرشفة", arabic
            ? "أعد تشغيل التقرير للحصول على جميع الصفوف." : "Run the report again to capture the full results.");
        String part = offset==0 && run.summary().rowCount()<=DOCUMENT_ROWS ? "" : "-part-" + (offset / DOCUMENT_ROWS + 1);
        return doc.table(run.data().columns().stream().map(column -> arabic ? column.titleAr() : column.title()).toList(),rows)
            .download("tmsOne.ai-" + run.summary().source().toLowerCase(java.util.Locale.ROOT) + part + ".pdf");
    }

    @GetMapping("/runs/{id}/print")
    ResponseEntity<String> print(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                                 @PathVariable UUID id,@RequestParam(defaultValue="en") String locale,@RequestParam(defaultValue="0") int offset) {
        var scope = reports.scope(user,tenantId,branchId);
        var run = exportable(scope,id);
        var report = reports.authorized(scope,run.summary().source(),true);
        boolean arabic = "ar".equals(locale);
        var output = new StringBuilder("""
            <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
            <style>body{font:14px Arial,sans-serif;margin:30px;color:#122344}h1{font-size:21px}table{border-collapse:collapse;width:100%}
            th,td{padding:7px;border:1px solid #c9d9ea;text-align:start;overflow-wrap:anywhere}th{background:#eef5fd}
            @media print{body{margin:12px}thead{display:table-header-group}tr{break-inside:avoid}}</style>
            <title>tmsOne.ai report</title></head>
            """);
        output.append(arabic?"<body dir=\"rtl\" lang=\"ar\">":"<body lang=\"en\">");
        output.append("<h1>").append(escaped(arabic?report.titleAr():report.title())).append("</h1><p>");
        if (run.definition().from()!=null) output.append(escaped(run.definition().from()+" — "+run.definition().to())).append(" · ");
        output.append(escaped(scope.currency())).append("</p>");
        var rows = documentRows(scope,run,offset);
        String range = documentRange(run,offset,rows.size());
        if (range!=null) output.append("<p dir=\"ltr\">").append(escaped(range)).append("</p>");
        if (run.data().truncated()) output.append(arabic?"<p>أعد تشغيل التقرير للحصول على جميع الصفوف.</p>":"<p>Run the report again to capture the full results.</p>");
        output.append("<table><thead><tr>");
        for (var column: run.data().columns()) output.append("<th>").append(escaped(arabic?column.titleAr():column.title())).append("</th>");
        output.append("</tr></thead><tbody>");
        for (List<String> row: rows) {
            output.append("<tr>");
            for (String cell: row) output.append("<td>").append(escaped(cell)).append("</td>");
            output.append("</tr>");
        }
        output.append("</tbody></table></body></html>");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html; charset=utf-8")).cacheControl(CacheControl.noStore())
            .header("Content-Security-Policy","default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
            .header("X-Content-Type-Options","nosniff").body(output.toString());
    }

    @GetMapping("/runs/{id}/xlsx")
    ResponseEntity<StreamingResponseBody> workbook(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                                   @PathVariable UUID id,@RequestParam(defaultValue="en") String locale) {
        var scope = reports.scope(user,tenantId,branchId);
        var run = exportable(scope,id);
        if (run.summary().rowCount()>1_048_575) throw invalid("Excel supports up to 1,048,575 data rows on one sheet. Download CSV for the complete result.");
        StreamingResponseBody workbook = output -> DatabaseScope.withBranch(tenantId,branchId,() -> {
            var exportScope = reports.ownerScope(scope.actor(),tenantId,branchId);
            var current = exportable(exportScope,id);
            AnalyticsWorkbook.write(output,current.data().columns(),"ar".equals(locale),consumer -> eachRow(exportScope,current,consumer));
            return null;
        });
        var filename = "tmsOne.ai-" + run.summary().source().toLowerCase(java.util.Locale.ROOT) + ".xlsx";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename,StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options","nosniff").body(workbook);
    }

    @PostMapping("/views")
    @ResponseStatus(HttpStatus.CREATED)
    SavedView save(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                   @Valid @RequestBody ViewInput input) {
        return jobs.saveView(reports.scope(user,tenantId,branchId),null,input);
    }

    @PutMapping("/views/{id}")
    SavedView editView(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                       @PathVariable UUID id,@Valid @RequestBody ViewInput input) {
        return jobs.saveView(reports.scope(user,tenantId,branchId),id,input);
    }

    @DeleteMapping("/views/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void remove(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                @PathVariable UUID id) {
        jobs.removeView(reports.scope(user,tenantId,branchId),id);
    }

    @PostMapping("/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    Schedule schedule(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                      @Valid @RequestBody ScheduleInput input) {
        return jobs.saveSchedule(reports.scope(user,tenantId,branchId),null,input);
    }

    @PutMapping("/schedules/{id}")
    Schedule editSchedule(@AuthenticationPrincipal CurrentUser user,@PathVariable UUID tenantId,@PathVariable UUID branchId,
                          @PathVariable UUID id,@Valid @RequestBody ScheduleInput input) {
        return jobs.saveSchedule(reports.scope(user,tenantId,branchId),id,input);
    }

    private RunDetail exportable(Scope scope, UUID id) {
        var run = jobs.runMetadata(scope,id);
        reports.authorized(scope,run.summary().source(),true);
        if (run.data()==null) throw new ResponseStatusException(HttpStatus.CONFLICT,"The report has no completed result");
        return run;
    }

    private GridQuery grid(Scope scope,GridInput input) {
        var rules = GridRules.parse(input.columnFilters()==null ? null : input.columnFilters().toString());
        if (!rules.isEmpty()) featureFlags.requireEnabled(scope.tenant(),Feature.GRID_FILTERS);
        return new GridQuery(input.q(),input.filterBy(),input.sortBy(),input.direction(),rules);
    }

    private ResponseEntity<StreamingResponseBody> gridWorkbook(Scope scope,GridInput input,String filenamePart,
                                                               Function<Scope,GridExport> prepare) {
        boolean arabic = input.arabic();
        featureFlags.requireEnabled(scope.tenant(),Feature.GRID_EXCEL_EXPORT);
        jobs.validateExportSize(prepare.apply(scope));
        StreamingResponseBody workbook = output -> DatabaseScope.withBranch(scope.tenant(),scope.branch(),() -> {
            var current = reports.ownerScope(scope.actor(),scope.tenant(),scope.branch());
            featureFlags.requireEnabled(current.tenant(),Feature.GRID_EXCEL_EXPORT);
            jobs.writeGrid(output,prepare.apply(current),arabic);
            return null;
        });
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment()
                .filename("tmsOne.ai-" + filenamePart + "-grid.xlsx",StandardCharsets.UTF_8).build().toString())
            .header("X-Content-Type-Options","nosniff").body(workbook);
    }

    private void eachRow(Scope scope, RunDetail run, Consumer<List<String>> consumer) {
        int offset = 0;
        while (offset<run.summary().rowCount()) {
            var rows = jobs.page(scope,run,offset,DOCUMENT_ROWS);
            if (rows.isEmpty()) throw new IllegalStateException("Completed report rows are missing");
            rows.forEach(consumer);
            offset += rows.size();
        }
    }

    private List<List<String>> documentRows(Scope scope, RunDetail run, int offset) {
        if (offset<0 || offset%DOCUMENT_ROWS!=0 || offset>0 && offset>=run.summary().rowCount()) {
            throw invalid("Select a valid report document part");
        }
        return jobs.page(scope,run,offset,DOCUMENT_ROWS);
    }

    private static String documentRange(RunDetail run, int offset, int size) {
        return run.summary().rowCount()>DOCUMENT_ROWS ? (offset+1) + "–" + (offset+size) + " / " + run.summary().rowCount() : null;
    }

    private static void validatePage(int offset, int limit) {
        if (offset<0 || limit<1 || limit>DOCUMENT_ROWS) throw invalid("Select a valid report result page");
    }

    private static void writeCsv(BufferedWriter writer, List<String> row, List<Boolean> textColumns) {
        var target = new StringBuilder();
        for (int i=0; i<row.size(); i++) {
            if (i>0) target.append(',');
            String cell = row.get(i)==null?"":row.get(i);
            if (textColumns.get(i) && cell.stripLeading().matches("(?s)^[=+@\\-].*")) cell="'"+cell;
            target.append('"').append(cell.replace("\"","\"\"")).append('"');
        }
        target.append("\r\n");
        try {
            writer.write(target.toString());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static String escaped(String input) {
        return input==null?"":input.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
            .replace("\"","&quot;").replace("'","&#39;");
    }

    record RunInput(@NotNull @Valid Spec definition, Boolean background) { }

    record GridInput(Integer offset,Integer limit,String q,String filterBy,String sortBy,String direction,
                     JsonNode columnFilters,String locale,List<String> columns) {
        int firstRow() { return offset==null ? 0 : offset; }
        int pageSize() { return limit==null ? 100 : limit; }
        boolean arabic() {
            if (locale==null || "en".equals(locale)) return false;
            if ("ar".equals(locale)) return true;
            throw invalid("Choose a supported report language");
        }
    }
}
