package cn.edu.ustc.scheduler.campus

import java.net.URI

/** Launch the school's student form, which owns the attempt, allowed file types, submission and receipt. */
class BbSubmission internal constructor(val url: String, val sessionCookies: List<String>) {
    companion object {
        internal fun attempt(origin: URI, sourceType: String, gradeId: String): URI {
            require(sourceType.isNotBlank() && gradeId.isNotBlank())
            return origin.resolve("/webapps/calendar/launch/attempt/_" + CampusHttp.encode(sourceType) + "-" + CampusHttp.encode(gradeId))
        }

        internal fun page(origin: URI, courseId: String, contentId: String): URI {
            require(courseId.isNotBlank() && contentId.isNotBlank())
            return origin.resolve("/webapps/assignment/uploadAssignment?course_id=" + CampusHttp.encode(courseId) +
                "&content_id=" + CampusHttp.encode(contentId) + "&mode=view")
        }
    }
}
