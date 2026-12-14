// The vehicle nose points toward negative X. Lateral Z and the lower
// hemisphere stay fixed while the top reflection wraps front to rear.
highp vec3 impulseFlowDirection(highp vec3 ray) {
    if (materialParams.impulseFlowPhase == 0.0 || ray.y <= 0.0) return ray;
    highp vec3 direction = normalize(ray);
    highp float sideSquared = direction.z * direction.z;
    highp float limit = max(sqrt(max(1.0 - sideSquared, 0.0)), 0.001);
    highp float along = (mod(-direction.x / limit + materialParams.impulseFlowPhase + 1.0, 2.0) - 1.0) * limit;
    highp float up = sqrt(max(1.0 - sideSquared - along * along, 0.0));
    highp vec3 shifted = vec3(-along, up, direction.z);
    return normalize(mix(direction, shifted, smoothstep(0.0, 0.15, direction.y)));
}

highp vec3 impulseReflectionDirection(highp vec3 ray) {
    highp vec3 direction = impulseFlowDirection(ray);
    // Three's longitude is atan(z, x). Filament's mirrored equirectangular
    // converter uses atan(-x, z). Rotate the lookup after scrolling in car space.
    return vec3(-direction.z, direction.y, direction.x);
}
