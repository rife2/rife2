/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.examples.crud.models;

import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

public class Story extends MetaData {
    private Integer id_;
    private String title_;
    private String slug_;
    private String section_;
    private String author_;
    private String status_ = "draft";
    private Date publishedOn_;
    private boolean featured_;
    private String summary_;
    private String body_;
    private List<Topic> topics_;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("title").notNull(true).notEmpty(true).maxLength(80).listed(true).position(0));
        addConstraint(new ConstrainedProperty("slug").notNull(true).regexp("[a-z0-9]+(-[a-z0-9]+)*").maxLength(60).unique(true));
        addConstraint(new ConstrainedProperty("section").notNull(true).inList("news", "culture", "sport").maxLength(10).listed(true).position(1));
        addConstraint(new ConstrainedProperty("author").notNull(true).notEmpty(true).maxLength(40).listed(true).position(2));
        addConstraint(new ConstrainedProperty("status").notNull(true).inList("draft", "review", "published").maxLength(10).editable(false).listed(true).position(3));
        addConstraint(new ConstrainedProperty("publishedOn").name("Published").editable(false).format(new SimpleDateFormat("d MMM yyyy HH:mm")).listed(true).position(4));
        addConstraint(new ConstrainedProperty("featured").name("On the front page"));
        addConstraint(new ConstrainedProperty("summary").maxLength(200));
        addConstraint(new ConstrainedProperty("body").notNull(true).notEmpty(true).maxLength(5000));
        addConstraint(new ConstrainedProperty("topics").manyToManyAssociation().listed(true).position(5));
    }

    public void    setId(Integer id)                { id_ = id; }
    public Integer getId()                          { return id_; }
    public void    setTitle(String title)           { title_ = title; }
    public String  getTitle()                       { return title_; }
    public void    setSlug(String slug)             { slug_ = slug; }
    public String  getSlug()                        { return slug_; }
    public void    setSection(String section)       { section_ = section; }
    public String  getSection()                     { return section_; }
    public void    setAuthor(String author)         { author_ = author; }
    public String  getAuthor()                      { return author_; }
    public void    setStatus(String status)         { status_ = status; }
    public String  getStatus()                      { return status_; }
    public void    setPublishedOn(Date publishedOn) { publishedOn_ = publishedOn; }
    public Date    getPublishedOn()                 { return publishedOn_; }
    public void    setFeatured(boolean featured)    { featured_ = featured; }
    public boolean isFeatured()                     { return featured_; }
    public void    setSummary(String summary)       { summary_ = summary; }
    public String  getSummary()                     { return summary_; }
    public void    setBody(String body)             { body_ = body; }
    public String  getBody()                        { return body_; }
    public void    setTopics(List<Topic> topics)    { topics_ = topics; }
    public List<Topic> getTopics()                  { return topics_; }
}
