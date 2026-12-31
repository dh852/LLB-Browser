package java.time.temporal

import java.time.LocalDate

object ChronoUnit { object DAYS { fun between(from: LocalDate, to: LocalDate) = to.toEpochDay() - from.toEpochDay() } }
