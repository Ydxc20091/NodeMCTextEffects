def _version(value, upper=False):
    return tuple(value) if isinstance(value, list) else (value, 2**31 - 1 if upper else 0)


def overlay_covers(overlay, target):
    if "min_format" in overlay and "max_format" in overlay:
        return _version(overlay["min_format"]) <= target <= _version(overlay["max_format"], upper=True)
    band = overlay["formats"]
    if isinstance(band, dict):
        low, high = band["min_inclusive"], band["max_inclusive"]
    elif isinstance(band, list):
        low, high = band
    else:
        low = high = band
    return low <= target[0] <= high
