/*
 * Copyright 2012-2025 CodeLibs Project and the Others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 */
package org.codelibs.fess.ds.backlog;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.codelibs.fess.entity.DataStoreParams;
import org.junit.jupiter.api.Test;

/** A crawl which could not read some data fails at its end; an item the user cannot access is skipped. */
public class BacklogDataStorePartialFailureTest extends BacklogDataStoreTestBase {

    private static final String ISSUE = "{\"id\":101,\"issueKey\":\"PROJ-1\",\"summary\":\"One\"}";

    private DataStoreParams noRetry() {
        final DataStoreParams paramMap = newParamMap();
        paramMap.put("max_retry_count", "0");
        return paramMap;
    }

    private static String issuePage() {
        return IntStream.range(0, BacklogClient.PAGE_SIZE)
                .mapToObj(i -> "{\"id\":" + i + ",\"issueKey\":\"PROJ-" + i + "\",\"summary\":\"s\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    @Test
    public void test_unreadableIssueListing_failsTheCrawl() {
        for (final int status : new int[] { 400, 408, 429, 500, 503 }) {
            recordedFailures.clear();
            enqueueProject(false, false, false);
            server.enqueue("issues", BacklogApiMockServer.error(status, status == 429 ? 13 : 0));

            crawlIncomplete(noRetry());

            assertEquals(1, recordedFailures.size());
        }
    }

    @Test
    public void test_inaccessibleIssueListing_isSkipped() {
        for (final int status : new int[] { 403, 404, 423 }) {
            recordedFailures.clear();
            enqueueProject(false, false, false);
            server.enqueue("issues", BacklogApiMockServer.error(status, 5));

            crawl(noRetry());

            assertEquals(1, recordedFailures.size());
        }
    }

    @Test
    public void test_laterPageOfIssues_failsTheCrawl() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.json(issuePage()));
        server.enqueue("issues", BacklogApiMockServer.error(404, 6));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("include_comments", "false");

        assertEquals(BacklogClient.PAGE_SIZE, crawlIncomplete(paramMap).size());
    }

    @Test
    public void test_laterPageOfComments_failsTheCrawl() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.json("[" + ISSUE + "]"));
        server.enqueue("issues/PROJ-1/comments",
                BacklogApiMockServer.json(IntStream.range(1, BacklogClient.PAGE_SIZE + 1)
                        .mapToObj(i -> "{\"id\":" + i + ",\"content\":\"c\"}")
                        .collect(Collectors.joining(",", "[", "]"))));
        server.enqueue("issues/PROJ-1/comments", BacklogApiMockServer.error(404, 6));

        assertEquals(1, crawlIncomplete(noRetry()).size());
    }

    @Test
    public void test_inaccessibleMembers_skipsProjectWithoutFailing() {
        server.enqueue("projects", BacklogApiMockServer.json("[" + projectJson(1, "PROJ", false, false, false) + "]"));
        server.enqueue("projects/PROJ/users", BacklogApiMockServer.error(403, 5));

        assertEquals(0, crawl(noRetry()).size());
        assertEquals(1, recordedFailures.size());
    }

    @Test
    public void test_unreadableMembers_failsTheCrawl() {
        server.enqueue("projects", BacklogApiMockServer.json("[" + projectJson(1, "PROJ", false, false, false) + "]"));
        server.enqueue("projects/PROJ/users", BacklogApiMockServer.error(500, 1));

        crawlIncomplete(noRetry());

        assertEquals(1, recordedFailures.size());
    }

    @Test
    public void test_configuredProject_inaccessibleMembers_failsTheCrawl() {
        server.enqueue("projects", BacklogApiMockServer.json("[" + projectJson(1, "PROJ", false, false, false) + "]"));
        server.enqueue("projects/PROJ/users", BacklogApiMockServer.error(403, 5));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("project_keys", "PROJ");

        crawlIncomplete(paramMap);
    }

    @Test
    public void test_configuredProject_inaccessibleIssueListing_failsTheCrawl() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.error(404, 6));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("project_keys", "PROJ");

        crawlIncomplete(paramMap);
    }

    @Test
    public void test_configuredProject_notVisible_failsTheCrawl() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.json("[" + ISSUE + "]"));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("project_keys", "PROJ,gone");

        assertEquals("the visible project is still crawled", 1, crawlIncomplete(paramMap).size());
        assertEquals(1, recordedFailures.size());
        assertEquals(SPACE + "/projects/GONE", recordedFailures.get(0).url());
    }

    @Test
    public void test_configuredProject_noResolvableMember_isStillSkipped() {
        server.enqueue("projects", BacklogApiMockServer.json("[" + projectJson(1, "PROJ", false, false, false) + "]"));
        server.enqueue("projects/PROJ/users", BacklogApiMockServer.json("[" + userJson(1, null, " ") + "]"));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("project_keys", "PROJ");

        assertEquals(0, crawl(paramMap).size());
    }

    @Test
    public void test_unreadableAttachment_failsTheCrawlEvenWithIgnoreError() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.json("[{\"id\":101,\"issueKey\":\"PROJ-1\",\"summary\":\"One\","
                + "\"attachments\":[{\"id\":10,\"name\":\"a.txt\",\"size\":1}]}]"));
        server.enqueue("issues/PROJ-1/attachments/10", BacklogApiMockServer.error(500, 1));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("ignore_error", "true");

        final List<Map<String, Object>> docs = crawlIncomplete(paramMap);

        assertEquals(1, docs.size());
        assertEquals(1, recordedFailures.size());
    }

    @Test
    public void test_redirectedDownload_isRecordedWithoutFailing() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.json("[{\"id\":101,\"issueKey\":\"PROJ-1\",\"summary\":\"One\","
                + "\"attachments\":[{\"id\":10,\"name\":\"a.txt\",\"size\":1}]}]"));
        server.enqueue("issues/PROJ-1/attachments/10", BacklogApiMockServer.redirect("https://files.example.com/a.txt"));

        assertEquals(1, crawl(noRetry()).size());
        assertEquals(1, recordedFailures.size());
        assertEquals(SPACE + "/view/PROJ-1#attachment-10", recordedFailures.get(0).url());
    }

    @Test
    public void test_redirectedListing_failsTheCrawl() {
        enqueueProject(false, false, false);
        server.enqueue("issues", BacklogApiMockServer.redirect("https://files.example.com/issues"));

        crawlIncomplete(noRetry());
    }

    @Test
    public void test_configuredProject_archived_isSkippedWithoutFailing() {
        server.enqueue("projects", BacklogApiMockServer.json("[" + projectJson(1, "PROJ", false, false, false) + "]"));
        server.enqueue("projects", BacklogApiMockServer
                .json("[" + projectJson(1, "PROJ", false, false, false) + "," + projectJson(2, "OLD", false, false, false) + "]"));
        server.enqueue("projects/PROJ/users", BacklogApiMockServer.json("[" + userJson(1, "alice", null) + "]"));
        server.enqueue("issues", BacklogApiMockServer.json("[" + ISSUE + "]"));
        final DataStoreParams paramMap = noRetry();
        paramMap.put("project_keys", "PROJ,old");

        assertEquals(1, crawl(paramMap).size());
        assertEquals(0, recordedFailures.size());
        assertEquals(2, server.getRequestCount("projects"));
        assertEquals("the archived project is not crawled", 0, server.getRequestCount("projects/OLD/users"));
    }
}
