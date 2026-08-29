package click.erikaalk.cadence.model

/** 一门课连同它的全部 session，同步与详情页都按这个粒度取数。 */
data class CourseWithSessions(
    val course: Course,
    val sessions: List<CourseSession>,
)
