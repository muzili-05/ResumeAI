package com.resumeai.analysis.service.impl;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** 模拟面试基础题库：按简历和 JD 里出现的技术关键词挑出候选题。 */
final class InterviewQuestionBank {

    private static final String RESOURCE = "interview/question-bank.md";
    private static final String GROUP_PREFIX = "## ";
    private static final String KEYWORDS_PREFIX = "关键词：";
    private static final String QUESTION_PREFIX = "- ";
    private static final int CANDIDATE_LIMIT = 10;

    private final List<Group> groups;

    /** 题库的一个分组，关键词命中时其中的题目才作为候选。 */
    private record Group(String name, List<String> keywords, List<String> questions) {

        /** 文本里出现任一关键词即命中；传入的文本已转成小写。 */
        boolean matches(String lowerText) {
            return keywords.stream().anyMatch(lowerText::contains);
        }
    }

    /** 用解析好的分组创建题库。 */
    private InterviewQuestionBank(List<Group> groups) {
        this.groups = groups;
    }

    /** 从 classpath 读取题库；文件缺失或分组不完整时直接报错，避免带着空题库启动。 */
    static InterviewQuestionBank load() {
        try (InputStream input = InterviewQuestionBank.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("缺少面试题库：" + RESOURCE);
            }
            return new InterviewQuestionBank(parse(new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList()));
        } catch (IOException exception) {
            throw new IllegalStateException("读取面试题库失败：" + RESOURCE, exception);
        }
    }

    /** 从简历和 JD 命中分组的题目里随机抽几道，每行一题并带分组名；一个分组都没命中时从全部分组里抽。 */
    String candidates(String resumeText, String jobDescription) {
        String lowerText = (resumeText + "\n" + jobDescription).toLowerCase(Locale.ROOT);
        List<Group> matched = groups.stream().filter(group -> group.matches(lowerText)).toList();
        List<String> questions = new ArrayList<>((matched.isEmpty() ? groups : matched).stream()
                .flatMap(group -> group.questions().stream().map(question -> "[" + group.name() + "] " + question))
                .toList());
        // 每场随机抽一部分，模型不会每次都挑同一道最贴项目的题。
        Collections.shuffle(questions);
        return questions.stream().limit(CANDIDATE_LIMIT).collect(Collectors.joining("\n"));
    }

    /** 按 `## 分组`、`关键词：`、`- 题目` 三种行解析题库，其余行（要点、说明）忽略。 */
    private static List<Group> parse(List<String> lines) {
        List<Group> groups = new ArrayList<>();
        String name = null;
        List<String> keywords = List.of();
        List<String> questions = new ArrayList<>();
        for (String line : lines) {
            if (line.startsWith(GROUP_PREFIX)) {
                addGroup(groups, name, keywords, questions);
                name = line.substring(GROUP_PREFIX.length()).trim();
                keywords = List.of();
                questions = new ArrayList<>();
            } else if (line.startsWith(KEYWORDS_PREFIX)) {
                keywords = Arrays.stream(line.substring(KEYWORDS_PREFIX.length()).split("、"))
                        .map(keyword -> keyword.trim().toLowerCase(Locale.ROOT))
                        .filter(keyword -> !keyword.isEmpty())
                        .toList();
            } else if (line.startsWith(QUESTION_PREFIX) && name != null) {
                questions.add(line.substring(QUESTION_PREFIX.length()).trim());
            }
        }
        addGroup(groups, name, keywords, questions);
        if (groups.isEmpty()) {
            throw new IllegalStateException("面试题库没有任何分组：" + RESOURCE);
        }
        return List.copyOf(groups);
    }

    /** 收尾一个分组；缺关键词或题目说明题库写错了，直接报错。 */
    private static void addGroup(List<Group> groups, String name, List<String> keywords, List<String> questions) {
        if (name == null) {
            return;
        }
        if (keywords.isEmpty() || questions.isEmpty()) {
            throw new IllegalStateException("面试题库分组缺少关键词或题目：" + name);
        }
        groups.add(new Group(name, keywords, List.copyOf(questions)));
    }
}
