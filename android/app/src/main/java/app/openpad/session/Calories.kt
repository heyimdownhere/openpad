// Walking calories from your weight (ACSM walking equation, level treadmill).
// The treadmill's own kcal assumes a default weight; with yours from Health
// Connect the numbers fit you. Pure, unit tested.
package app.openpad.session

/** Total burned during the walk, and the part above resting (what "active calories" means). */
data class WalkKcal(val total: Double, val active: Double)

/**
 * VO2 (ml/kg/min) = 0.1 × speed (m/min) + 3.5 at rest; 1 litre O2 ≈ 5 kcal.
 * Over a walk: active = 0.0005 × kg × metres, resting = 0.0175 × kg × minutes.
 * Grade is 0: the C2S has no incline. Null without a usable walk or weight.
 */
fun walkKcal(meters: Int, seconds: Int, kg: Double?): WalkKcal? {
    if (kg == null || kg !in 25.0..350.0 || meters <= 0 || seconds <= 0) return null
    val active = 0.0005 * kg * meters
    val resting = 0.0175 * kg * (seconds / 60.0)
    return WalkKcal(active + resting, active)
}

/** The walk with calories worked out from [kg] (treadmill's figure kept when there's no weight). */
fun Session.withWeight(kg: Double?): Session =
    walkKcal(distance, seconds, kg)?.let { copy(energy = Math.round(it.total).toInt()) } ?: this
