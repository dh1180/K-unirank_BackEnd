package com.kunirank.api.university.entity;

import jakarta.persistence.*;

/** Read mapping for campus addresses already collected by the import pipeline. */
@Entity
@Table(name="university_campuses")
public class UniversityCampus {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) @Column(name="campus_id") private Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="university_id") private University university;
    @Column(length=50) private String source;
    @Column(name="campus_name",length=150) private String name;
    @Column(length=255) private String address;
    @Column(length=100) private String region;
    protected UniversityCampus() {}
    public Long getId(){return id;}
    public University getUniversity(){return university;}
    public String getSource(){return source;}
    public String getName(){return name;}
    public String getAddress(){return address;}
    public String getRegion(){return region;}
}
